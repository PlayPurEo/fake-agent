# AGENTS.md

本文件是 `fake-agent` 后端项目的开发约定，生成或修改代码时必须遵守。

## 1. 对象类统一使用传统类 + Lombok

适用于 DTO、VO、请求/响应对象、实体等所有“对象类”。

- 使用传统 `class`，**不要使用 `record`**。
- **不要显式编写 getter / setter**，统一由 Lombok 生成。
- 类上**必须同时**存在以下四个注解：
  - `@Data`
  - `@Builder`
  - `@AllArgsConstructor`
  - `@NoArgsConstructor`
- **必须实现 `java.io.Serializable`**，并显式声明 `private static final long serialVersionUID = 1L;`。

示例：

```java
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    private String prompt;
}
```

本准则对后续新增或修改的对象类生效；已有代码如需统一，按本准则重构。

## 2. 仅使用 JDK 11 及之前的语法

只可以使用 JDK 11 以及之前的语法，之后的都不要用，因为其他部署的机器的 JDK 大部分都是 JDK 11。

## 3. Bean 注入统一使用注解字段注入

依赖注入统一使用 `@Autowired` 字段注入，**不要使用构造器注入**。被注入的字段不要声明为 `final`。

示例：

```java
@RestController
public class ChatController {

    @Autowired
    private LlmService llmService;
}
```

## 4. Service 接口入参使用外层对象透传

Service 接口方法统一接收外层请求对象（DTO / Request），**不要拆成多个基础类型参数**。
新增字段时只改对象类，不改 Service 接口签名。

示例：

```java
public interface CaseTaskService {

    Flux<LlmChunk> review(CaseTaskRequest request);
}
```

## 5. 接口与方法必须有明确注释

所有**接口**和**方法**（含 public 方法与包级可见方法）都必须写 Javadoc，说明其职责与行为，不允许只有方法签名没有注释；Controller 的 HTTP 端点方法同样适用。

- **接口**：说明这个接口负责什么、与相邻接口的职责边界、调用方应依赖它做什么。
- **方法**：说明做了什么、关键参数的含义、返回值的构成；有边界行为时要写清楚，例如空值/找不到时的返回或异常、状态码、是否幂等、是否异步或阻塞。
- 用 `{@code ...}` 包裹字段名、状态码、方法名等标识符，`<p>` 分段，风格与现有 `LlmService` / `ChatSessionService` 的 Javadoc 保持一致。
- 私有方法若逻辑不直观（如涉及状态机、并发、文件原子写），也要补充说明；简单到一眼能看懂的 private 方法可不写。
- 本规则对新增或修改的代码生效；不要为了补注释一次性重写所有存量代码，改动到哪里就补齐到哪里。

示例：

```java
/**
 * 按 ID 读取一个完整会话，包含摘要与全部已提交的问答轮次。
 *
 * @param id 会话 ID，须为已保存的会话
 * @return 会话内容；不存在时以 {@code 404 NOT_FOUND} 错误终止
 */
Mono<ChatSession> find(UUID id);
```

## 6. Maven 多模块结构

后端采用 Maven 多模块，父 pom 为 `packaging=pom`，子模块固定为：

- `fake-agent-service`：Service 接口与共享 model（DTO / 枚举 / LLM 消息对象）
- `fake-agent-dao`：数据访问层占位
- `fake-agent-service-impl`：Service 实现、配置类
- `fake-agent-web`：Controller 与 HTTP 接口
- `fake-agent-app`：启动类、`application.yml`、`skills` 资源，打包成可执行 jar

新增代码按上述职责放入对应模块，不要重新堆回父模块。

## 7. 编码风格偏好：Stream 与 lambda

这是一条**建议性偏好**，不是强制规则：在集合遍历、过滤、映射、分组等场景，优先使用 Java 8 引入的 Stream API 和 lambda 表达式，写法更简洁、意图更清晰。

例如遍历并转换集合时，倾向：

```java
List<String> names = users.stream()
        .map(User::getName)
        .collect(Collectors.toList());
```

而非手写 `for` 循环累加。

注意：

- Stream / lambda 是 Java 8 特性，与第 2 条「仅使用 JDK 11 及之前语法」不冲突，可放心使用。
- 保持适度：复杂逻辑或可读性反而下降时，用普通循环更清楚，不必强求。
- 已有代码不必为此专门重构，新增或修改时自然采用即可。
