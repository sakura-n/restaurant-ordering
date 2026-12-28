package com.example.restaurant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/recipes")
@Tag(name = "AI 菜谱", description = "管理员使用 AI 为新菜品生成建议食材、烹饪步骤和制作信息。")
class AiRecipeController {
    private final ObjectMapper objectMapper;

    AiRecipeController(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Value("${app.admin-password:}")
    private String adminPassword;

    @Value("${app.ai.api-key:}")
    private String apiKey;

    @Value("${app.ai.base-url}")
    private String baseUrl;

    @Value("${app.ai.model}")
    private String model;

    @PostMapping("/suggest")
    @Operation(summary = "AI 生成菜谱建议",
            description = "管理员接口。调用 DeepSeek Flash，根据菜品名称和分类返回食材及用量、做法步骤、预计制作时间和难度。需要在 config/application-secret.yml 配置 DeepSeek API Key；AI 返回内容应由管理员复核后再保存。")
    @SecurityRequirement(name = "AdminApiKey")
    MenuController.ApiResponse<RecipeSuggestion> suggest(
            @Parameter(description = "管理员密码。", required = true)
            @RequestHeader("X-Admin-Key") String adminKey,
            @Valid @RequestBody RecipeRequest request) {
        if (adminPassword.isBlank() || !java.security.MessageDigest.isEqual(
                adminPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                adminKey.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNAUTHORIZED, "请先通过管理密码验证");
        }
        if (apiKey.isBlank()) throw new IllegalStateException("请在 config/application-secret.yml 配置 DeepSeek API Key");

        String prompt = "为中餐菜单的“" + request.name() + "”（" + request.category()
                + "）生成家常菜谱。只返回 JSON 对象，包含 ingredients（含用量的字符串数组）、"
                + "steps（按顺序的步骤数组）、cookingTime 和 difficulty。";
        Map<String, Object> payload = Map.of(
                "model", model,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", "你是专业中餐厨师，菜谱实用、安全、用量清晰。"),
                        Map.of("role", "user", "content", prompt)));
        try {
            Map<?, ?> response = RestClient.builder().baseUrl(baseUrl)
                    .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .build().post().uri("/chat/completions").body(payload).retrieve().body(Map.class);
            if (response == null || !(response.get("choices") instanceof List<?> choices) || choices.isEmpty()
                    || !(choices.getFirst() instanceof Map<?, ?> choice)
                    || !(choice.get("message") instanceof Map<?, ?> message)
                    || !(message.get("content") instanceof String content)) {
                throw new IllegalStateException("AI 返回内容格式不正确");
            }
            RecipeSuggestion suggestion = objectMapper.readValue(content, RecipeSuggestion.class);
            if (suggestion.ingredients() == null || suggestion.ingredients().isEmpty()
                    || suggestion.steps() == null || suggestion.steps().isEmpty()) {
                throw new IllegalStateException("AI 未生成完整的食材和做法，请重试");
            }
            return MenuController.ApiResponse.ok(suggestion);
        } catch (RestClientException e) {
            throw new IllegalStateException("AI 菜谱生成失败，请检查服务端配置后重试", e);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AI 返回内容无法解析，请重试", e);
        }
    }

    @Schema(description = "AI 菜谱生成条件")
    record RecipeRequest(
            @Schema(description = "需要生成菜谱的菜品名称，最多 80 个字符。", example = "鱼香肉丝")
            @NotBlank @Size(max = 80) String name,
            @Schema(description = "菜品分类，最多 40 个字符。", example = "炒菜")
            @NotBlank @Size(max = 40) String category) {}
    @Schema(description = "AI 返回的菜谱建议")
    record RecipeSuggestion(List<String> ingredients, List<String> steps, String cookingTime, String difficulty) {}
}
