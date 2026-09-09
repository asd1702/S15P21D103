package com.ssafy._dollars.global.config;


import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("4dollars API")
                        .version("1.0")
                        .description("증권사 계좌 연동 기반 주식 챗봇 서비스 API"));
    }
}
