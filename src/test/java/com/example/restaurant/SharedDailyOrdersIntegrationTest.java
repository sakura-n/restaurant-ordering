package com.example.restaurant;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:shared-order-test;DB_CLOSE_DELAY=-1")
class SharedDailyOrdersIntegrationTest {
    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void sharesSelectionAndAllowsEditingTodaysSubmittedOrder() {
        JsonNode menu = rest.getForObject("/api/menu", JsonNode.class);
        long firstDishId = menu.path("dishes").get(0).path("id").asLong();
        long secondDishId = menu.path("dishes").get(1).path("id").asLong();

        JsonNode firstDevice = changeSelection(firstDishId, 1);
        assertEquals(1, firstDevice.path("selection").get(0).path("quantity").asInt());
        JsonNode secondDevice = rest.getForObject("/api/orders/today", JsonNode.class);
        assertEquals(firstDevice.path("selection"), secondDevice.path("selection"));

        changeSelection(firstDishId, 1);
        JsonNode sharedBoard = rest.getForObject("/api/orders/today", JsonNode.class);
        assertEquals(2, sharedBoard.path("selection").get(0).path("quantity").asInt());

        JsonNode submission = rest.postForObject("/api/orders/today", null, JsonNode.class);
        assertTrue(submission.path("success").asBoolean());
        String orderNo = submission.path("data").path("orderNo").asText();
        JsonNode submittedBoard = submission.path("data").path("board");
        assertEquals(0, submittedBoard.path("selection").size());
        assertEquals(1, submittedBoard.path("orders").size());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> edit = new HttpEntity<>(
                Map.of("items", List.of(Map.of("dishId", secondDishId, "quantity", 3))), headers);
        JsonNode editedBoard = rest.exchange(
                "/api/orders/today/" + orderNo, HttpMethod.PUT, edit, JsonNode.class).getBody();
        JsonNode editedOrder = editedBoard.path("data").path("orders").get(0);
        assertEquals(secondDishId, editedOrder.path("items").get(0).path("dishId").asLong());
        assertEquals(3, editedOrder.path("items").get(0).path("quantity").asInt());

        JsonNode otherDeviceAfterEdit = rest.getForObject("/api/orders/today", JsonNode.class);
        assertEquals(3, otherDeviceAfterEdit.path("orders").get(0).path("items").get(0).path("quantity").asInt());
        assertFalse(otherDeviceAfterEdit.path("selection").size() > 0);

        changeSelection(secondDishId, 1);
        JsonNode mergedSubmission = rest.postForObject("/api/orders/today", null, JsonNode.class);
        assertEquals(orderNo, mergedSubmission.path("data").path("orderNo").asText());
        JsonNode mergedBoard = mergedSubmission.path("data").path("board");
        assertEquals(1, mergedBoard.path("orders").size());
        assertEquals(1, mergedBoard.path("orders").get(0).path("items").size());
        assertEquals(4, mergedBoard.path("orders").get(0).path("items").get(0).path("quantity").asInt());

        jdbc.update("INSERT INTO menu_order(order_no, status) VALUES (?, '待制作')", "legacy-duplicate");
        long duplicateOrderId = jdbc.queryForObject("SELECT MAX(id) FROM menu_order", Long.class);
        jdbc.update("INSERT INTO menu_order_item(order_id, dish_id, dish_name, quantity) VALUES (?, ?, ?, ?)",
                duplicateOrderId, secondDishId, menu.path("dishes").get(1).path("name").asText(), 2);

        JsonNode mergedHistory = rest.getForObject("/api/orders/today", JsonNode.class);
        assertEquals(1, mergedHistory.path("orders").size());
        assertEquals(orderNo, mergedHistory.path("orders").get(0).path("orderNo").asText());
        assertEquals(6, mergedHistory.path("orders").get(0).path("items").get(0).path("quantity").asInt());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM menu_order", Integer.class));
    }

    private JsonNode changeSelection(long dishId, int delta) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Integer>> request = new HttpEntity<>(Map.of("delta", delta), headers);
        return rest.exchange(
                "/api/orders/today/items/" + dishId, HttpMethod.PUT, request, JsonNode.class).getBody();
    }
}
