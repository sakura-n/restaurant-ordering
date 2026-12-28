package com.example.restaurant;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableScheduling
@OpenAPIDefinition(info = @Info(
        title = "炸廚房樣品点单 API",
        version = "1.0.0",
        description = "提供菜单查询、分类与菜品管理、图片上传、顾客下单、订单管理和 AI 菜谱生成接口。"))
@SecurityScheme(
        name = "AdminApiKey",
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-Admin-Key",
        description = "先调用 POST /api/admin/session 验证 config/application-admin-secret.yml 中配置的密码；此后将同一密码作为 X-Admin-Key 请求头。")
public class RestaurantOrderingApplication {
    public static void main(String[] args) {
        SpringApplication.run(RestaurantOrderingApplication.class, args);
    }
}
