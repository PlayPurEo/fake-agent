# fake-agent

`fake-agent` 是一个**调用大模型进行对话的流式服务**：把 OpenAI 兼容的 Chat Completions 接口封装成 SSE，供调用方逐 token 消费。

它本身不实现模型推理，核心是三件事：

1. 用 `WebClient` 非阻塞调用上游模型，把 SSE delta 转成 `message` / `reasoning` 分片；
2. 以 `text/event-stream` 实时推给调用方，超时与背压贯穿全链路；
3. 按会话保存多轮问答，下一轮由**后端**拼接历史上下文，并支持图片对话。

此外附带一个「用例评审」单轮场景（skill 提示词模板 + 两个接口），只是本服务的一个示例用法，见文末「附：用例评审场景」。

前端仓库：`fake-agent-front`（同目录的兄弟项目），默认通过 `/api` 代理访问本服务。

---

## 功能概览

| 能力 | 接口 | 说明 |
| --- | --- | --- |
| 流式对话 | `POST /api/chat/stream` | 传 `prompt` 或一张图片（`image`）；带 `sessionId` 即延续多轮会话 |
| 会话列表 | `GET /api/chat/sessions` | 会话 ID、标题与更新时间，按最近更新排序 |
| 会话详情 | `GET /api/chat/sessions/{id}` | 摘要与完整问答（含图片），跨用户 / 不存在返回 404 |
| 删除会话 | `DELETE /api/chat/sessions/{id}` | 删除会话文件与索引；正在生成时返回 409，重复删除幂等 |

对话接口是主体；白名单之外的 `/api/**` 未登录一律返回 **401 + JSON**（不重定向），登录与账号接口见下表。另有两个用例评审单轮接口，见文末附录。

### 多轮会话与历史上下文

`POST /api/chat/stream` 带 `sessionId`（UUID）即启用会话，省略时是纯单轮、不读写历史。前端请求体只带 `sessionId` 与本轮 `prompt` / `image`；**身份由后端从 Reactor Context（`ReactiveSecurityContextHolder`）读取，不来自请求体**，历史上下文也由后端从本地会话文件读取后拼进模型的 `messages`。

- **裁剪**：`ChatSessionServiceImpl.history()` 从最近一轮往前累计，最多 20 轮、合计最多 32,000 个 UTF-16 字符（user + assistant 一并计数），超预算即停，旧轮次不再进入请求。历史轮只发文本，带图时降级为 `"[图片] " + prompt`；原图仍存于会话文件供页面恢复。
- **落盘时机**：`streamTurn()` 用 `Flux.using` 按 `(userId, sessionId)` 复合键给同一会话加锁（重复生成返回 `409`），流过程中收集 `message` 分片；正常完成且收到非空回答后才 `commit()` 追加 `ChatTurn`（含 `durationSeconds` 耗时）、更新时间并原子替换文件，之后 Controller 才追加 `done`。异常、取消、上游未给完成信号（`requireCompletion`）或空回答都不写文件，避免半截回答污染历史。标题取首条提问压空白后的前 40 个码点，纯图片会话为「图片聊天」。`ChatSessionService` 的 `list()` / `delete()` 现返回 `Mono<List<SessionSummary>>` / `Mono<Void>`，`find()` / `streamTurn()` 内部从 Reactor Context 取 userId，接口参数列表不变。
- **存储与隔离**：默认 `~/.fake-agent/sessions/<userId>/<UUID>.json`，`--fake-agent.chat.directory` 指定根目录；账号存 `~/.fake-agent/users.json`（`--fake-agent.auth.directory` 覆盖该目录），权限 `rw-------`，只存账号名 + BCrypt 哈希，`roles` 预留（admin 为 `ADMIN`、注册用户 `USER`，第一版不做接口级角色区分），内置 `admin/admin` 仅在账号表为空时种子化一次、重启不覆盖已改密码。`FileSessionRepository` 启动时扫两层目录（子目录名即 userId）建索引，索引按 `(userId, sessionId)` 复合键隔离；`list/find/save/delete` 都带 userId 归属校验，跨用户查不到返回 **404 而非 403**；生成锁 `active` 的 key 也是复合键。保存时先写目标用户目录内的临时文件再 `ATOMIC_MOVE` 替换；删除会话删除对应文件并移出索引（生成中的会话不可删，返回 `409`）。文件里只有已提交的轮次。

### 图片对话

`/api/chat/stream` 的 `image` 可选：`data` 是纯 base64（不含 `data:` 前缀），`mediaType` 允许 `image/jpeg`（也接受非标准别名 `image/jpg`）/ `image/png` / `image/webp` / `image/gif`，其它类型返回 `400`。`image/jpg` 会被规范化成 `image/jpeg` 再拼 data URI（模型只认标准 MIME）。后端把图片转成 `data:<mediaType>;base64,<data>` 塞进 OpenAI 的 `image_url`，与 prompt 组成多模态 content 数组；无图时仍走纯文本字符串，完全向后兼容。图片只在本次请求携带，历史轮次只发文本标记（见上节）。

---

## 技术栈

| 项 | 版本 / 选型 |
| --- | --- |
| 框架 | Spring Boot **2.7.18**（WebFlux，非 Spring MVC） |
| 安全 | Spring Security **5.7**（`spring-boot-starter-security` → `SecurityWebFilterChain`） |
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
    DAO["fake-agent-dao<br/>会话文件读写"]

    APP --> WEB
    APP --> IMPL
    WEB --> SVC
    IMPL --> SVC
    IMPL --> DAO
    DAO --> SVC
```

| 模块 | 职责 | 关键类 |
| --- | --- | --- |
| `fake-agent-service` | 对外契约与共享模型，不含业务实现 | `LlmService`、`ChatSessionService`、`AuthService` / `UserStore`、`CaseTaskService`、`SkillPromptService`，及 `ChatRequest` / `SingleChatRequest` / `ChatSession` / `ChatTurn` / `SessionSummary` 等 DTO |
| `fake-agent-dao` | 本地会话文件与摘要索引、账号文件 | `FileSessionRepository`、`FileAccountRepository` |
| `fake-agent-service-impl` | 服务实现、配置绑定、WebClient 声明 | `OpenAiCompatibleLlmService`、`ChatSessionServiceImpl`、`AuthServiceImpl`、`SecurityConfig` / `AuthContext`、`CaseTaskServiceImpl`、`SkillPromptServiceImpl`、`LlmProperties`、`WebClientConfig` |
| `fake-agent-web` | Controller，只做入参校验与 `LlmChunk` → SSE 转换 | `ChatController`（含两个会话 GET）、`AuthController`、`CaseReviewController`、`CaseSupplementController` |
| `fake-agent-app` | `SpringBootApplication`、`application.yml`、`skills/` 资源、可执行 jar | `FakeAgentApplication` |

依赖方向严格由上层指向下层：`web` / `service-impl` 只依赖 `service` 的接口，`app` 负责组装。Controller 不拼提示词、不直接调模型。

### 一次请求的数据流

```mermaid
sequenceDiagram
    participant C as 前端 / curl
    participant W as ChatController
    participant L as OpenAiCompatibleLlmService
    participant S as ChatSessionServiceImpl
    participant M as OpenAI 兼容模型服务

    C->>W: POST /api/chat/stream (prompt / image / sessionId)
    W->>W: 校验入参
    W->>L: streamChat(request)
    L->>S: 有 sessionId 时载入并拼接历史
    S-->>L: 历史 messages + 本轮输入
    L->>M: POST /v1/chat/completions (stream=true)
    M-->>L: SSE delta (content / reasoning_content)
    L-->>W: Flux<LlmChunk> (message / reasoning)
    S->>S: 流正常完成后原子落盘本轮
    W-->>C: SSE: message / reasoning … done
```

关键设计：

- **`LlmService` 只有两个入口**：`streamChat(ChatRequest)` 用于多轮对话（按 `sessionId` 载入历史、支持图片，见「多轮会话与历史上下文」），`streamSingleChat(SingleChatRequest)` 用于纯单轮（不读写会话历史，供附录里的用例评审场景使用）。两者的 `profileName` 都是可选字段，为空时回退到 `llm.default-profile`。
- **Controller 无业务逻辑**：只校验入参，把 `Flux<LlmChunk>` 映射成 `ServerSentEvent<String>`，并在末尾追加一条 `event: done`、`data: [DONE]`。
- **单轮场景的提示词**放 `system` 角色、`user` 传空字符串，由 `SkillPromptServiceImpl` 从 classpath 读 `.md` 模板并用 `String.format` 填 `%s`；详见附录。

---

## 流式输出原理

上一节描述了「数据怎么流」，本节解释「为什么这样实现」。核心是三个响应式概念：**WebFlux / WebClient 的分工、`Flux` 操作符链、背压**。

### WebFlux 与 WebClient：同一技术栈的两端

| 角色 | 是什么 | 在本项目中的位置 |
| --- | --- | --- |
| WebFlux | 响应式 Web 框架（`spring-webflux` 模块），含服务端与客户端两部分 | 服务端 `@RestController` 把 `Flux<LlmChunk>` 写成 SSE 响应 |
| WebClient | WebFlux 内置的**非阻塞 HTTP 客户端**，替代 `RestTemplate` | `OpenAiCompatibleLlmService` 用它调用大模型 `/v1/chat/completions` |

二者共用底层 **Project Reactor（`Mono` / `Flux`）+ Netty 事件循环**，所以背压信号能从前端一路传到 WebClient，再传到大模型——这条链是「端到端」的。

### `Flux`：一条会陆续到达数据的管道

- `Flux<T>` 代表 **0..N 个元素的异步序列**（`Mono<T>` 是 0..1 个）；三种信号：`onNext` × N 个元素，最后以 `onComplete`（正常结束）或 `onError`（异常结束）收尾。
- **惰性**：你写的 `webClientBuilder...bodyToFlux(...).concatMap(...)` 只是「装配一条管道」，此时没有数据流动，也没有向大模型发请求。真正发请求是在 Controller `return` 之后、**WebFlux 框架替你调用 `subscribe()`** 的那一刻。
- **背压**：`Flux` 遵守 Reactive Streams 协议，下游通过 `request(n)` 告诉上游「我只要 n 个」，上游就只发 n 个。

### 上游调用链逐行拆解

```java
return webClientBuilder.build()
    .post()
    .uri(uri)
    .header(HttpHeaders.AUTHORIZATION, "Bearer " + profile.getApiKey())
    .contentType(MediaType.APPLICATION_JSON)
    .accept(MediaType.TEXT_EVENT_STREAM)
    .bodyValue(request)
    .retrieve()
    .bodyToFlux(SSE_TYPE)           // → Flux<ServerSentEvent<String>>
    .concatMap(this::extractChunk); // → Flux<LlmChunk>
```

- `.retrieve()` 发起请求，并把非 2xx 响应转成错误信号。
- `.bodyToFlux(SSE_TYPE)`：把上游 SSE 字节流按事件拆开，每个 `data: {...}` 成为 `Flux` 中的一个 `ServerSentEvent<String>` 元素。
- `.concatMap(this::extractChunk)`：**映射 + 展平**。`extractChunk` 返回的是 `Flux<LlmChunk>`（不是单个 `LlmChunk`），如果换成 `.map(...)`，结果会变成 `Flux<Flux<LlmChunk>>`——流里套流，前端拿到的是「流对象」而不是文本。`concatMap` 把每个事件映射成一个小流，再把这些小流**按顺序首尾相接**，摊平成一条 `Flux<LlmChunk>`。

`extractChunk`（`OpenAiCompatibleLlmService`）按内容返回三种小流：

| 返回 | 场景 | 对下游的影响 |
| --- | --- | --- |
| `Flux.just(chunk)` | `delta.content`（`message`）或 `reasoning_content`（`reasoning`）非空 | 产出 1 个 `LlmChunk` |
| `Flux.empty()` | `[DONE]`、心跳、空 delta | 不产出元素，继续处理下一个事件 |
| `Flux.error(...)` | JSON 解析失败 | 整条流报错终止 |

**内部小流的 `onComplete` 会被 `concatMap` 消费掉**——它的含义只是「这个事件处理完了」，不会传给下游。所以一个 `Flux.empty()` 不会让外层流结束，更不会提前触发下面的 `done`。

为什么不用 `flatMap`？`concatMap` 等上一个内部流走完才订阅下一个，**严格保序**；`flatMap` 并发订阅、谁先完成谁先发，可能把 token 顺序打乱。当前 `extractChunk` 返回的都是立即完成的小流，串行几乎没有性能损失。

### `done` 事件何时拼接

```java
llmService.streamChat(request)
    .map(chunk -> ServerSentEvent.builder(chunk.getText()).event(chunk.getType()).build())
    .concatWith(Mono.just(ServerSentEvent.builder("[DONE]").event("done").build()));
```

`concatWith` 作用在**流级**：先完整播完左边那条流，再播右边的 `Mono.just(done)`。`Mono.just(done)` 是冷发布者，不订阅就不发出元素；`concatWith` 在左边**正常 `onComplete`** 时才订阅它。

| 左边流的情况 | 是否拼 `done` |
| --- | --- |
| 发了 N 个 chunk 后正常完成 | 会，接在最后一个 chunk 之后 |
| 空 `Flux.empty()`（也属正常完成） | 会，`done` 几乎立刻出现 |
| 中途 `onError` 或被取消 | **不会** |

完成信号是这样一层层传上来的：

```
大模型关闭 SSE 连接
    → WebClient / Netty 读到 HTTP 响应体尽头（EOF）
    → bodyToFlux 解码器发出 onComplete
    → concatMap 转发 onComplete（外层结束 + 内部小流都处理完）
    → concatWith 订阅 Mono.just(done)，写出 event: done
```

注意区分两个「结束」：上游的 `data: [DONE]` 是**数据标记**，`extractChunk` 把它转成 `Flux.empty()` 直接丢弃；前端收到的 `event: done` 是 **Controller 自己追加的结束标记**。让 `Flux` 真正结束的是 HTTP 连接关闭，不是 `[DONE]` 这行文本。

### 超时控制：防止流无限挂起

SSE 是长连接，如果上游发完数据却不关连接、或中途卡死，流就永远不会结束，前端会一直转圈。项目在三个层面设了超时，配置集中在 `llm.timeouts`（`LlmProperties.Timeouts`）：

| 层 | 配置项 | 默认值 | 作用位置 | 防的是什么 |
| --- | --- | --- | --- | --- |
| TCP 建连 | `connect` | 10s | `WebClientConfig` 里 HttpClient 的 `CONNECT_TIMEOUT_MILLIS` | 连不上上游、一直卡在握手 |
| 等首字节 | `response` | 60s | `timeout(Mono.delay(response), ...)` 的首个计时器 | 上游迟迟不吐第一个 token（reasoning 模型首 token 慢，故留足余量） |
| 流空闲 | `idle` | 120s | `timeout(..., ignored -> Mono.delay(idle))` 的逐项计时器 | 流中途断流、两次事件间隔过长 |

关键实现点：

- **没有用 `HttpClient.responseTimeout()`**。在 reactor-netty 1.0.x（Boot 2.7 所用版本）里，它的语义是「两次网络读之间的最大间隔」（read-idle），对整个响应周期生效；拿它当「等响应头超时」配置会在模型长时间思考时误杀长流。所以改用 Reactor 的 **`timeout(Publisher<U> first, Function<T, Publisher<V>> next)`** 重载，用 `Mono.delay(duration)` 当计时器：首个事件用 `response` 计时，其后每个事件用 `idle` 重新计时，语义正好对应「等首 token」和「流空闲」两层。注意 Reactor 3.4（Boot 2.7 所用版本）**没有** `timeout(Duration, Function<T, Duration>)` 这个重载，别写成那个签名。
- **超时会转成可读错误**：`.onErrorMap(TimeoutException.class, ...)` 把超时包装成带说明的 `IllegalStateException`，WebFlux 返回 500，前端 `chat.js` 的 `response.ok` 检查会捕获并显示错误，不会静默挂起。
- **配置可覆盖**：三个值都是 `Duration`，支持 `10s` / `2m` 等写法，无需改代码；换慢速模型时把 `response` / `idle` 调大即可。

### 背压：下游的速度决定上游的速度

背压解决的是「生产快、消费慢」时数据堆积在内存的问题：**下游说「我现在能吃多少」，上游就只生产多少，绝不硬塞**。截图里那种 `out.write()` + `flush()` 的手动推模式没有背压，缓冲区满了只能阻塞线程；本项目整条链是拉模型。

跨三层看，真正叫 `request(n)` 的信号只在第三层出现：

| 层次 | 机制 | 有 `n` 吗 |
| --- | --- | --- |
| 前端 JS（`api/chat.js`） | `reader.read()` 主动拉取；不调用就不从网络缓冲区取数 | 没有 |
| TCP / HTTP | 滑动窗口：浏览器不取数据 → 窗口缩小 → 服务端发送变慢 | 没有（隐式） |
| 服务端 WebFlux | Netty 写入器按 socket 可写量生成 `request(n)`，沿 Flux 链反向传到 WebClient → 大模型 | **有** |

所以前端代码里没有任何 `request(n)`；**`n` 是服务端框架生成的**，前端的 `read()` 节奏只是整条链的最终驱动力。想亲眼看到它，可在链上临时加：

```java
.doOnRequest(n -> log.info("下游请求了 {} 个元素", n))
```

一句话总结：**`Flux` 是管道，`concatMap` 把每个 SSE 事件摊平成 chunk，`concatWith` 在正常结束时补一个 `done`，背压让大模型按前端的消费速度供数据。**

---

## 目录结构

```
fake-agent/
├── pom.xml                          # 父 pom：Boot 2.7.18、JDK 11、Lombok 版本与注解处理器
├── AGENTS.md                        # 开发约定（对象类、语法、注入方式、Service 入参、模块结构）
├── fake-agent-service/              # 接口 + model
│   └── src/main/java/com/fakeagent/{service,model/{dto,enums,llm}}/
├── fake-agent-dao/                  # 本地会话文件仓库
├── fake-agent-service-impl/         # 实现 + 配置
│   └── src/main/java/com/fakeagent/{service/impl,config}/
├── fake-agent-web/                  # Controller
│   └── src/main/java/com/fakeagent/controller/
└── fake-agent-app/
    ├── src/main/java/com/fakeagent/FakeAgentApplication.java
    └── src/main/resources/
        ├── application.yml
        └── skills/                  # 用例评审场景的提示词模板（.md）
```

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

服务默认监听 `http://localhost:8080`；内置 `admin/admin` 仅在账号表为空时种子化，调用业务接口需先登录带上 `SESSION` cookie。`mvn test` 43 个测试全绿。

### 快速验证

```bash
# 单轮对话
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"prompt":"你好"}'

# 多轮：先取会话列表，再用同一个 sessionId 续聊（历史由后端拼接）
curl http://localhost:8080/api/chat/sessions
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"<UUID>","prompt":"接着刚才的说"}'
```

`-N` 必须加，否则 curl 会缓冲住流式输出。先 `POST /login`（表单 `username/password`，`-c/-b` 复用 `SESSION` cookie），未登录时 `/api/**` 返回 401。`sessionId` 由调用方生成并复用，首个成功轮次才会写出会话文件。

---

## 配置

全部集中在 `fake-agent-app/src/main/resources/application.yml`，不需要额外的本地配置文件：

```yaml
server:
  port: 8080

spring:
  codec:
    max-in-memory-size: 8MB   # WebFlux 默认仅 256KB，图片转 base64 后会超出

llm:
  default-profile: case-review       # 未指定 profile 时使用的场景名
  timeouts:                          # SSE 流式调用超时
    connect: 10s                     # TCP 建连
    response: 60s                    # 等第一个 SSE 事件（含首 token）
    idle: 120s                       # 流中两次事件的最大间隔
  profiles:
    case-review:
      base-url: http://127.0.0.1:47831/v1   # 以 /v1 结尾，不要拼 /chat/completions
      api-key: yisi                          # 本地模型的占位 Key
      model-name: qwen4-35b-a3b-ud-q4_k_xl
```

| 字段 | 说明 |
| --- | --- |
| `spring.codec.max-in-memory-size` | WebFlux 请求体缓冲上限，默认 256KB；图片对话需调大（如 `8MB`） |
| `llm.default-profile` | 未显式指定 profile 时使用的配置名 |
| `llm.timeouts.*` | `connect` / `response` / `idle` 三个 `Duration`（如 `10s`、`2m`），含义见「超时控制」 |
| `fake-agent.chat.directory` | 会话根目录，默认 `~/.fake-agent/sessions`（其下按 userId 分子目录）；见「多轮会话与历史上下文」 |
| `fake-agent.auth.directory` | 账号目录，默认 `~/.fake-agent`，内含 `users.json`（账号名 + BCrypt 哈希、`rw-------`）；见「多轮会话与历史上下文」 |
| `llm.profiles.<场景名>.base-url` | OpenAI 兼容服务根地址，代码会自动补 `/chat/completions` |
| `llm.profiles.<场景名>.api-key` | 以 `Bearer <key>` 放入请求头 |
| `llm.profiles.<场景名>.model-name` | 请求体 `model` 字段 |

新增模型只需在 `profiles` 下加一组，并在 `LlmScenario` 枚举里增加对应值；调用方在 `ChatRequest.profileName` 或 `SingleChatRequest.profileName` 里指定场景名，留空则用 `llm.default-profile`。`LlmProperties.requireProfile(name)` 会在配置缺失、缺 `base-url` 或 `model-name` 时直接报错，避免运行时才失败。

不想改文件时可用启动参数覆盖，例如：

```bash
java -jar fake-agent-app/target/fake-agent-app-0.0.1-SNAPSHOT.jar \
  --llm.profiles.case-review.api-key=your-key \
  --llm.profiles.case-review.base-url=http://127.0.0.1:47831/v1
```

> 提交到远端时 `api-key` 使用占位值；本地调试请改回真实 Key 或用上面的启动参数覆盖。

---

## API 文档

对话主接口为 `POST` + `application/json`，返回 `text/event-stream`；两个会话 GET 返回 JSON。Spring Security（Boot 2.7 / Security 5.7）过滤链白名单仅 `/api/auth/register`、`/api/auth/me`、`/login`、`/api/auth/logout`，其余 `/api/**` 未登录返回 **401 + JSON**（不重定向）；`POST /login` 为表单编码 `username/password`，成功 200 并下发 `SESSION` cookie（HttpOnly、SameSite=Lax），失败 401，第一版关闭 CSRF，靠同源 + SameSite=Lax 兜底。身份由后端从 Reactor Context 读取，请求体不带 userId。`/api/chat/stream` 的可选字段：`sessionId`（UUID，带上即启用多轮会话，历史由后端拼接）、`image`（见「图片对话」）、`profileName`（留空用 `llm.default-profile`）；必填不满足或媒体类型非法时返回 `400`，会话读写见「多轮会话与历史上下文」。

| 接口 | 请求体 | 必填 / 状态 |
| --- | --- | --- |
| `POST /api/auth/register` | `{"username":"...","password":"..."}` | 开放；成功 201，重名 409 |
| `POST /login` | 表单 `username/password` | 开放；成功 200 + `SESSION` cookie，失败 401 |
| `GET /api/auth/me` | — | 开放；已登录 200 用户信息，未登录 401 |
| `PUT /api/auth/password` | `{"oldPassword":"...","newPassword":"..."}` | 需登录（401）；旧密码错 400，成功 200 |
| `POST /api/auth/logout` | — | 需登录（401）；成功 200 |
| `/api/chat/stream` | `{"sessionId":"<UUID>","prompt":"...","image":{"data":"<base64>","mediaType":"image/png"},"profileName":"..."}` | `prompt` 或 `image` 至少一个；未登录 401 |
| `/api/chat/sessions` | — | 仅当前用户会话；未登录 401 |
| `/api/chat/sessions/{id}` | — | `{id}` 为 UUID，跨用户 / 不存在返回 404；未登录 401 |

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
5. 接口与方法必须有明确的 Javadoc，写清职责、参数、返回值与边界行为（见 AGENTS.md 第 5 条）；
6. 固定五个 Maven 子模块，新增代码按职责放入对应模块。

### 常见注意事项

- **Lombok 注解处理器**：父 pom 的 `maven-compiler-plugin` 显式声明了 `annotationProcessorPaths`（1.18.48），因为新版本 JDK 下 Boot 2.7 默认管理的 Lombok 过旧会导致 getter/setter 不生成。
- **`WebClient.Builder`**：`WebClientConfig` 显式声明该 Bean，避免在某些启动方式下拿不到 builder。

---

## 附：用例评审场景

一个附带的**单轮示例场景**，用来展示「skill 提示词模板 + 入参」的编排方式，不参与对话主链路。提示词放 `system` 角色、`user` 传空字符串；`SkillPromptServiceImpl` 从 classpath 读 `.md`，用 `String.format` 填 `%s`，`null` 一律转空字符串（评审模板 2 个占位符，补充模板 1 个）。模板在 `skills/` 下，读取走 `ClassPathResource`，**改完必须重新打包**才会生效。

| 接口 | 请求体 | 必填 |
| --- | --- | --- |
| `/api/case-review/stream` | `{"caseContent":"...","requirementContent":"..."}` | `caseContent`（需求可选） |
| `/api/case-supplement/stream` | `{"reviewResult":"..."}` | `reviewResult` |

`CaseTaskRequest` 是两者共用的 DTO，必填为空返回 `400`。评审按 8 个维度输出结论（规则见 `skills/case-review/references/review-rules.md`，核心判据是「新测试人员仅凭用例文字能否独立完成并验证出确定结果」）；补充用例要求输出「共补充测试用例 N 条」+ 一个 json 代码块 `{"total": N, "json": [...]}`，每条含 `testPointName` / `testContent` / `testProcess` / `condition` / `caseName` / `preCondition` / `steps` / `caseProperty` / `priority` / `testStage`，评审通过时为 `total: 0, json: []`。

两个接口彼此独立，前端在评审结论流式结束后**自动**把整段结论作为 `reviewResult` 调用补充接口。它们是单轮任务、不进入聊天历史，且通过 `SingleChatRequest` 显式带上 `LlmScenario.CASE_REVIEW.getProfileName()`，不依赖 `llm.default-profile`。

```bash
curl -N -X POST http://localhost:8080/api/case-review/stream \
  -H 'Content-Type: application/json' \
  -d '{"caseContent":"1 登录模块\n1.1 输入正确密码登录","requirementContent":"密码 8-20 位"}'
```

---

## 相关仓库

- 前端：[`fake-agent-front`](../fake-agent-front/README.md) —— React 19 + Vite 7，提供对话界面与会话管理，另附用例评审工作台。
