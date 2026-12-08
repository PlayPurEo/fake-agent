# fake-agent

`fake-agent` 是一个面向测试用例工作流的后端服务：把 **OpenAI 兼容的大模型接口**封装成流式 SSE 服务，并在其上提供「用例评审 → 补充用例」两个业务能力。

它本身不实现模型推理，只做三件事：

1. 统一转发 OpenAI Chat Completions 协议的流式响应（`reasoning` / `message` 分片）；
2. 以「skill 提示词模板 + 入参」的方式编排业务场景；
3. 以 `text/event-stream` 把结果实时推给调用方（前端 `fake-agent-front`）。

前端仓库：`fake-agent-front`（同目录的兄弟项目），默认通过 `/api` 代理访问本服务。

---

## 功能概览

| 能力 | 接口 | 说明 |
| --- | --- | --- |
| 普通流式对话 | `POST /api/chat/stream` | 传 `prompt`，直接转发模型回答 |
| 用例评审 | `POST /api/case-review/stream` | 传入用例数据 + 可选需求，按 8 大维度输出评审结论 |
| 补充用例 | `POST /api/case-supplement/stream` | 传入评审结论，输出「总条数 + JSON 用例数组」 |

两个业务接口彼此独立，但前端会在评审结论流式结束后**自动**把整段结论作为 `reviewResult` 调用补充接口，形成一条无需二次操作的流水线。后端不保存会话、不落库，所有内容都由调用方传入。

### 用例评审的 8 个维度

来自 `skills/case-review/references/review-rules.md`：可执行性、预期结果、覆盖率、金融数据一致性与账务平衡、合规性与监管报送、安全与权限最小化、系统兼容性与环境异构性、业务流程闭环与状态机完整性。核心判据是「新测试人员仅凭用例文字能否独立完成并验证出确定结果」。缺少需求文档时，依赖需求的维度会标注「无法充分判断」，不会臆造需求。

### 补充用例的输出格式

模型被要求只输出两样东西：第一行为「共补充测试用例 N 条」，随后是一个标记为 json 的 Markdown 代码块（三个反引号包裹），内容为 `{"total": N, "json": [...]}`。每条用例包含 `testPointName`、`testContent`、`testProcess`、`condition`、`caseName`、`preCondition`、`steps`（`name` / `description` / `stepExpectedResult`）、`caseProperty`（正例/反例），以及 `priority`（高/中/低）与 `testStage`（SIT/UAT）。评审结论为「通过」时输出 `total: 0, json: []`。

---

## 技术栈

| 项 | 版本 / 选型 |
| --- | --- |
| 框架 | Spring Boot **2.7.18**（WebFlux，非 Spring MVC） |
| 响应式 | Project Reactor `Flux`（`reactor-core` 在 service 模块显式声明） |
| 编译目标 | **Java 11**（`java.version=11`、`maven.compiler.release=11`） |
| HTTP 客户端 | `WebClient`（`spring-boot-starter-webflux`） |
| JSON | Jackson 2.13.x（由 Spring Boot 2.7 依赖管理，经 WebFlux starter 传递，未显式声明版本） |
| 代码生成 | Lombok **1.18.48**（父 pom 显式指定并配置 annotation processor） |
| 构建 | Maven 多模块，父 pom `packaging=pom` |
| 上游模型 | 任意 OpenAI 兼容服务，当前配置为本地 Strata `/v1` |

> 项目刻意锁定 Boot 2.7 + JDK 11 语法，以便部署到仍是 JDK 11 的机器。构建机可以使用更高版本 JDK（开发机为 JDK 25），但产物字节码与语法都按 11 处理。

---

## 架构

### 模块划分与依赖

```mermaid
flowchart TD
    APP["fake-agent-app<br/>启动类 / application.yml / skills 资源<br/>打包为可执行 jar"]
    WEB["fake-agent-web<br/>Controller / HTTP 入参校验 / SSE 封装"]
    IMPL["fake-agent-service-impl<br/>Service 实现 / 配置类 / WebClient"]
    SVC["fake-agent-service<br/>Service 接口 / DTO / 枚举 / LLM 模型对象"]
    DAO["fake-agent-dao<br/>数据访问层占位"]

    APP --> WEB
    APP --> IMPL
    WEB --> SVC
    IMPL --> SVC
    IMPL --> DAO
```

| 模块 | 职责 | 关键类 |
| --- | --- | --- |
| `fake-agent-service` | 对外契约与共享模型，不含业务实现 | `LlmService`、`CaseTaskService`、`SkillPromptService`、`ChatRequest`、`CaseTaskRequest`、`LlmChunk`、`OpenAiChatRequest`、`LlmScenario` |
| `fake-agent-dao` | 数据访问层占位，当前只有 `package-info.java` | — |
| `fake-agent-service-impl` | 服务实现、配置绑定、WebClient 声明 | `OpenAiCompatibleLlmService`、`CaseTaskServiceImpl`、`SkillPromptServiceImpl`、`LlmProperties`、`WebClientConfig` |
| `fake-agent-web` | Controller，只做入参校验与 `LlmChunk` → SSE 转换 | `ChatController`、`CaseReviewController`、`CaseSupplementController` |
| `fake-agent-app` | `SpringBootApplication`、`application.yml`、`skills/` 资源、可执行 jar | `FakeAgentApplication` |

依赖方向严格由上层指向下层：`web` / `service-impl` 只依赖 `service` 的接口，`app` 负责组装。Controller 不拼提示词、不直接调模型。

### 一次请求的数据流

```mermaid
sequenceDiagram
    participant C as 前端 / curl
    participant W as Controller
    participant T as CaseTaskServiceImpl
    participant S as SkillPromptServiceImpl
    participant L as OpenAiCompatibleLlmService
    participant M as OpenAI 兼容模型服务

    C->>W: POST JSON (SSE 期望)
    W->>W: 校验必填字段
    W->>T: review(request) / supplement(request)
    T->>S: loadXxxPrompt(request)
    S->>S: 读模板 + String.format 填充 %s
    S-->>T: systemPrompt
    T->>L: streamChatWithSystem(systemPrompt, "case-review")
    L->>M: POST /v1/chat/completions (stream=true)
    M-->>L: SSE delta (content / reasoning_content)
    L-->>T: Flux<LlmChunk> (message / reasoning)
    T-->>W: Flux<LlmChunk>
    W-->>C: SSE: message / reasoning … done
```

关键设计：

- **业务提示词放 `system` 角色，`user` 传空字符串**，避免把用户输入与规则混在一起；`LlmService.streamChatWithSystem` 负责这个消息结构。
- **场景配置显式传入**：两个业务方法都使用 `LlmScenario.CASE_REVIEW.getProfileName()`，不依赖 `llm.default-profile`；默认 profile 只给普通对话兜底。
- **Controller 无业务逻辑**：只校验 `caseContent` / `reviewResult` / `prompt` 非空，把 `Flux<LlmChunk>` 映射成 `ServerSentEvent<String>`，并在末尾追加一条 `event: done`、`data: [DONE]`。
- **skill 只是模板**：`SkillPromptServiceImpl` 从 classpath 读 `.md`，用 `String.format` 填 `%s`，`null` 一律转空字符串。评审模板有 2 个占位符（用例内容、需求），补充模板有 1 个（评审结论）。

---

## 目录结构

```
fake-agent/
├── pom.xml                          # 父 pom：Boot 2.7.18、JDK 11、Lombok 版本与注解处理器
├── AGENTS.md                        # 开发约定（对象类、语法、注入方式、Service 入参、模块结构）
├── fake-agent-service/              # 接口 + model
│   └── src/main/java/com/fakeagent/{service,model/{dto,enums,llm}}/
├── fake-agent-dao/                  # DAO 占位
├── fake-agent-service-impl/         # 实现 + 配置
│   └── src/main/java/com/fakeagent/{service/impl,config}/
├── fake-agent-web/                  # Controller
│   └── src/main/java/com/fakeagent/controller/
└── fake-agent-app/
    ├── src/main/java/com/fakeagent/FakeAgentApplication.java
    └── src/main/resources/
        ├── application.yml
        └── skills/
            ├── case-review/
            │   ├── SKILL.md                       # 技能定义与执行流程
            │   └── references/review-rules.md    # 8 维度评审规则（2 个 %s）
            └── case-supplement/
                ├── SKILL.md
                └── references/supplementary.md   # 生成规则与 JSON 示例（1 个 %s）
```

`skills/` 目前放在 `fake-agent-app` 模块，读取走 `ClassPathResource`，因此换到任意模块都可以，只要打包后在 classpath 上的相对路径保持 `skills/...`。

---

## 快速开始

### 环境要求

- JDK 11+（构建机可用更高版本，产物按 11 编译）
- Maven 3.6+
- 一个可用的 OpenAI 兼容模型服务，且 `/v1/chat/completions` 支持 `stream=true`

### 构建与启动

```bash
cd fake-agent
mvn clean package
java -jar fake-agent-app/target/fake-agent-app-0.0.1-SNAPSHOT.jar
```

服务默认监听 `http://localhost:8080`。

### 快速验证

```bash
# 普通对话
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"prompt":"你好"}'

# 用例评审
curl -N -X POST http://localhost:8080/api/case-review/stream \
  -H 'Content-Type: application/json' \
  -d '{"caseContent":"1 登录模块\n1.1 输入正确密码登录","requirementContent":"密码 8-20 位"}'
```

`-N` 必须加，否则 curl 会缓冲住流式输出。

---

## 配置

全部集中在 `fake-agent-app/src/main/resources/application.yml`，不需要额外的本地配置文件：

```yaml
server:
  port: 8080

llm:
  default-profile: case-review       # 普通对话默认使用的场景名
  profiles:
    case-review:
      base-url: http://127.0.0.1:47831/v1   # 以 /v1 结尾，不要拼 /chat/completions
      api-key: yisi                          # 本地模型的占位 Key
      model-name: qwen4-35b-a3b-ud-q4_k_xl
```

| 字段 | 说明 |
| --- | --- |
| `llm.default-profile` | 未显式指定 profile 时使用的配置名 |
| `llm.profiles.<场景名>.base-url` | OpenAI 兼容服务根地址，代码会自动补 `/chat/completions` |
| `llm.profiles.<场景名>.api-key` | 以 `Bearer <key>` 放入请求头 |
| `llm.profiles.<场景名>.model-name` | 请求体 `model` 字段 |

新增模型只需在 `profiles` 下加一组，并在 `LlmScenario` 枚举里增加对应值；调用方通过 `streamChat(prompt, profileName)` 指定。`LlmProperties.requireProfile(name)` 会在配置缺失、缺 `base-url` 或 `model-name` 时直接报错，避免运行时才失败。

不想改文件时可用启动参数覆盖，例如：

```bash
java -jar fake-agent-app/target/fake-agent-app-0.0.1-SNAPSHOT.jar \
  --llm.profiles.case-review.api-key=your-key \
  --llm.profiles.case-review.base-url=http://127.0.0.1:47831/v1
```

> 提交到远端时 `api-key` 使用占位值；本地调试请改回真实 Key 或用上面的启动参数覆盖。

---

## API 文档

三个接口均为 `POST` + `application/json`，返回 `text/event-stream`。

| 接口 | 请求体 | 必填字段 |
| --- | --- | --- |
| `/api/chat/stream` | `{"prompt":"..."}` | `prompt` |
| `/api/case-review/stream` | `{"caseContent":"...","requirementContent":"..."}` | `caseContent`（需求可选） |
| `/api/case-supplement/stream` | `{"reviewResult":"..."}` | `reviewResult` |

`CaseTaskRequest` 是评审与补充共用的 DTO：评审用前两个字段，补充用 `reviewResult`。必填字段为空时返回 `400 Bad Request`。

### SSE 事件

每个片段是一个 `ServerSentEvent<String>`，`data` 是**原始文本片段**，`event` 名为：

| event | 含义 |
| --- | --- |
| `message` | 模型正式回答（`choices[0].delta.content`），前端只消费这个 |
| `reasoning` | 模型思考过程（`reasoning_content`），前端默认不展示 |
| `done` | 结束标记，`data: [DONE]` |

示例：

```
event: message
data: ## 结论

event: message
data: 存在问题

event: done
data: [DONE]
```

> 注意：Spring 5.3 的 `ServerSentEvent` 写入器在 `data:` 后不会额外补空格，token 自身的前导空格属于内容。消费端应保留 `data:` 之后的全部字符，不能 `trim()`，否则英文单词会粘连。

---

## 开发约定

完整规则见仓库根目录的 [AGENTS.md](./AGENTS.md)，摘要：

1. 对象类用传统 `class`（禁用 `record`），必须同时带 Lombok 的 `@Data` / `@Builder` / `@AllArgsConstructor` / `@NoArgsConstructor`，实现 `Serializable` 并声明 `serialVersionUID = 1L`；
2. 只用 JDK 11 及之前的语法；
3. Bean 注入统一用 `@Autowired` 字段注入，不用构造器注入，字段不加 `final`；
4. Service 接口方法接收外层请求对象，不拆成多个基础类型参数；
5. 固定五个 Maven 子模块，新增代码按职责放入对应模块。

### 常见注意事项

- **Lombok 注解处理器**：父 pom 的 `maven-compiler-plugin` 显式声明了 `annotationProcessorPaths`（1.18.48），因为新版本 JDK 下 Boot 2.7 默认管理的 Lombok 过旧会导致 getter/setter 不生成。
- **`WebClient.Builder`**：`WebClientConfig` 显式声明该 Bean，避免在某些启动方式下拿不到 builder。
- **修改 skill 提示词后必须重新打包**：`.md` 是打进 jar 的 classpath 资源，直接改源文件不会影响正在运行的 jar。
- **当前无持久化**：`fake-agent-dao` 只是占位，会话与结果都不落库。

---

## 相关仓库

- 前端：[`fake-agent-front`](../fake-agent-front/README.md) —— React 19 + Vite 7，提供对话与用例评审三栏工作台。
