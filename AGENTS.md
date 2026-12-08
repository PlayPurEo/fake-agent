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
