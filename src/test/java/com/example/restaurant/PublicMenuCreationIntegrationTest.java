package com.example.restaurant;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:public-menu-creation-test;DB_CLOSE_DELAY=-1",
                "app.admin-password=test-admin-password",
                "app.upload-dir=./target/test-uploads"
        })
class PublicMenuCreationIntegrationTest {
    @Autowired
    private TestRestTemplate rest;

    @Test
    void createsCategoryAndDishWithConfiguredAdminPassword() {
        String categoryName = "测试-" + UUID.randomUUID().toString().substring(0, 8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Admin-Key", "test-admin-password");
        ResponseEntity<JsonNode> categoryResponse = rest.postForEntity("/api/categories",
                new HttpEntity<>(Map.of("name", categoryName), headers), JsonNode.class);

        assertEquals(HttpStatus.OK, categoryResponse.getStatusCode());
        long categoryId = categoryResponse.getBody().path("data").path("id").asLong();

        ResponseEntity<JsonNode> dishResponse = rest.postForEntity("/api/dishes", new HttpEntity<>(Map.of(
                "categoryId", categoryId,
                "name", "测试菜品",
                "description", "",
                "imageUrl", "",
                "cookingTime", "",
                "difficulty", "",
                "ingredients", List.of(),
                "steps", List.of()), headers), JsonNode.class);

        assertEquals(HttpStatus.OK, dishResponse.getStatusCode());
        assertEquals("测试菜品", dishResponse.getBody().path("data").path("name").asText());
        assertEquals(categoryId, dishResponse.getBody().path("data").path("categoryId").asLong());
    }

    @Test
    void acceptsConfiguredAdminPassword() {
        assertFalse(MenuController.constantTimeEquals("test-admin-password", "not-the-password"));
        ResponseEntity<JsonNode> login = rest.postForEntity(
                "/api/admin/session", Map.of("password", "test-admin-password"), JsonNode.class);

        assertEquals(HttpStatus.OK, login.getStatusCode());
    }
}
