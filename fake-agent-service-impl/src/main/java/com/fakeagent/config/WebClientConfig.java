package com.fakeagent.config;

import io.netty.channel.ChannelOption;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

/**
 * WebClient 配置：显式声明 Builder，并设置 TCP 连接超时。
 *
 * <p>响应阶段的超时（等首字节、流空闲）在 LlmService 的响应式链上用 {@code timeout} 操作符处理，
 * 见 {@link com.fakeagent.service.impl.OpenAiCompatibleLlmService}。
 */
@Configuration(proxyBeanMethods = false)
public class WebClientConfig {

    @Autowired
    private LlmProperties properties;

    @Bean
    public WebClient.Builder webClientBuilder() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS,
                        (int) properties.getTimeouts().getConnect().toMillis());
        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient));
    }
}
