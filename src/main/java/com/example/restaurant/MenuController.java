package com.example.restaurant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.Date;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@Tag(name = "菜单与订单", description = "面向顾客的菜单/下单接口，以及需要管理员密码的菜单删除和订单管理接口。")
class MenuController {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    MenuController(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Value("${app.admin-password:}")
    private String adminPassword;

    @Value("${app.upload-dir}")
    private String uploadDirectory;

    @GetMapping("/menu")
    @Operation(summary = "获取完整菜单",
            description = "公开接口。返回按显示顺序排列的菜品分类及其菜品列表，菜品包含名称、分类、图片地址、制作时间、难度、食材和步骤，不包含价格。")
    MenuResponse menu() {
        List<Category> categories = jdbc.query(
                "SELECT id, name FROM menu_category ORDER BY position, id",
                (rs, row) -> new Category(rs.getLong("id"), rs.getString("name")));
        List<Dish> dishes = jdbc.query(
                "SELECT d.id, d.category_id, c.name AS category, d.name, d.description, "
                        + "d.image_url, d.cooking_time, d.difficulty, d.ingredients_json, d.steps_json "
                        + "FROM menu_dish d JOIN menu_category c ON c.id = d.category_id ORDER BY d.id DESC",
                (rs, row) -> new Dish(
                        rs.getLong("id"), rs.getLong("category_id"), rs.getString("category"),
                        rs.getString("name"), rs.getString("description"),
                        rs.getString("image_url"), rs.getString("cooking_time"), rs.getString("difficulty"),
                        readList(rs.getString("ingredients_json")), readList(rs.getString("steps_json"))));
        return new MenuResponse(categories, dishes);
    }

    @GetMapping("/orders/today")
    @Operation(summary = "查询今日共享点单",
            description = "公开接口。返回上海时区当天所有设备共享的待下单菜品和已提交订单；列表在每日零点切换到新的一天。")
    @Transactional
    synchronized DailyBoard todayBoard() {
        return dailyBoard(businessDate());
    }

    @PutMapping("/orders/today/items/{dishId}")
    @Operation(summary = "增减今日共享清单菜品",
            description = "公开接口。将指定菜品在上海时区当天的全站共享清单中增加或减少 1 份；所有设备轮询今日共享点单接口后看到相同清单。每种菜品最多 50 份，全日最多 30 种。")
    @Transactional
    synchronized DailyBoard updateDailySelection(
            @Parameter(description = "菜单菜品 ID。", required = true) @PathVariable long dishId,
            @Valid @RequestBody DailySelectionChange request) {
        if (request.delta() == 0) throw new IllegalArgumentException("数量变化必须为 1 或 -1");
        LocalDate date = businessDate();
        int dishExists = jdbc.queryForObject("SELECT COUNT(*) FROM menu_dish WHERE id = ?", Integer.class, dishId);
        if (dishExists == 0) throw new IllegalArgumentException("菜品不存在或已下架");

        int quantity = dailyQuantity(date, dishId);
        if (request.delta() > 0) {
            if (quantity >= 50) throw new IllegalArgumentException("每种菜品最多加入 50 份");
            if (quantity == 0 && dailySelection(date).size() >= 30) {
                throw new IllegalArgumentException("今日共享清单最多包含 30 种菜品");
            }
            if (quantity == 0) {
                jdbc.update("INSERT INTO menu_daily_selection(selection_date, dish_id, quantity) VALUES (?, ?, 1)",
                        Date.valueOf(date), dishId);
            } else {
                jdbc.update("UPDATE menu_daily_selection SET quantity = ?, updated_at = CURRENT_TIMESTAMP "
                                + "WHERE selection_date = ? AND dish_id = ?",
                        quantity + 1, Date.valueOf(date), dishId);
            }
        } else if (quantity == 1) {
            jdbc.update("DELETE FROM menu_daily_selection WHERE selection_date = ? AND dish_id = ?",
                    Date.valueOf(date), dishId);
        } else if (quantity > 1) {
            jdbc.update("UPDATE menu_daily_selection SET quantity = ?, updated_at = CURRENT_TIMESTAMP "
                            + "WHERE selection_date = ? AND dish_id = ?",
                    quantity - 1, Date.valueOf(date), dishId);
        }
        return dailyBoard(date);
    }

    @PostMapping("/orders/today")
    @Operation(summary = "提交今日共享清单",
            description = "公开接口。将全站今日共享清单作为一笔待制作订单保存，并清空待下单清单；已提交订单保留在今日列表中，直到上海时区次日零点后不再显示。")
    @Transactional
    synchronized ApiResponse<DailyOrderReceipt> submitDailySelection() {
        LocalDate date = businessDate();
        List<DailySelectionItem> selection = dailySelection(date);
        if (selection.isEmpty()) throw new IllegalArgumentException("今日共享清单为空");
        if (selection.size() > 30) throw new IllegalArgumentException("每笔订单最多 30 种菜品");
        List<OrderLine> lines = selection.stream()
                .map(item -> new OrderLine(item.dishId(), item.name(), item.quantity()))
                .toList();
        DailyOrderHeader existing = mergeDailyOrders(date);
        OrderReceipt receipt;
        if (existing == null) {
            receipt = storeOrder(lines);
        } else {
            List<OrderLine> combined = new ArrayList<>(orderItems(existing.id()));
            combined.addAll(lines);
            combined = mergeOrderLines(combined);
            if (combined.size() > 30) throw new IllegalArgumentException("每日订单最多包含 30 种菜品");
            if (combined.stream().anyMatch(line -> line.quantity() > 50)) {
                throw new IllegalArgumentException("每日订单中每种菜品最多 50 份");
            }
            jdbc.update("DELETE FROM menu_order_item WHERE order_id = ?", existing.id());
            insertOrderItems(existing.id(), combined);
            jdbc.update("UPDATE menu_order SET status = '待制作' WHERE id = ?", existing.id());
            receipt = new OrderReceipt(existing.orderNo());
        }
        jdbc.update("DELETE FROM menu_daily_selection WHERE selection_date = ?", Date.valueOf(date));
        return ApiResponse.ok(new DailyOrderReceipt(receipt.orderNo(), dailyBoard(date)));
    }

    @PutMapping("/orders/today/{orderNo}")
    @Operation(summary = "修改今日订单",
            description = "公开接口。替换当天订单中的菜品和份数；订单仅在上海时区创建当天可修改，菜品必须仍在当前菜单中。")
    @Transactional
    synchronized ApiResponse<DailyBoard> updateTodayOrder(
            @Parameter(description = "当天订单号。", required = true) @PathVariable String orderNo,
            @Valid @RequestBody OrderRequest request) {
        LocalDate date = businessDate();
        mergeDailyOrders(date);
        OffsetDateTime start = date.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        OffsetDateTime end = date.plusDays(1).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        Long orderId = jdbc.query(
                "SELECT id FROM menu_order WHERE order_no = ? AND created_at >= ? AND created_at < ?",
                rs -> rs.next() ? rs.getLong("id") : null, orderNo, start, end);
        if (orderId == null) throw new IllegalArgumentException("订单不存在或已过可修改日期");

        Set<Long> dishIds = new HashSet<>();
        List<OrderLine> lines = new ArrayList<>();
        for (OrderItem item : request.items()) {
            if (!dishIds.add(item.dishId())) throw new IllegalArgumentException("订单中不能重复添加同一道菜");
            DishRow dish = jdbc.query("SELECT id, name FROM menu_dish WHERE id = ?",
                    rs -> rs.next() ? new DishRow(rs.getLong("id"), rs.getString("name")) : null, item.dishId());
            if (dish == null) throw new IllegalArgumentException("有菜品已下架，请刷新菜单");
            lines.add(new OrderLine(dish.id(), dish.name(), item.quantity()));
        }
        jdbc.update("DELETE FROM menu_order_item WHERE order_id = ?", orderId);
        insertOrderItems(orderId, lines);
        return ApiResponse.ok(dailyBoard(date));
    }

    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Shanghai")
    @Transactional
    void clearExpiredDailySelection() {
        jdbc.update("DELETE FROM menu_daily_selection WHERE selection_date < ?", Date.valueOf(businessDate()));
    }

    @PostMapping("/admin/session")
    @Operation(summary = "验证管理员密码",
            description = "验证 config/application-admin-secret.yml 中 app.admin-password 配置。成功后前端在当前管理菜单会话中保存密码，并在后续管理请求的 X-Admin-Key 请求头中发送；密码错误时返回 401。")
    ResponseEntity<ApiResponse<Void>> authenticate(@RequestBody PasswordRequest request) {
        if (adminPassword.isBlank()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.error("请配置 config/application-admin-secret.yml 中的 app.admin-password"));
        }
        return constantTimeEquals(adminPassword, request.password())
                ? ResponseEntity.ok(ApiResponse.ok(null))
                : ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error("管理密码不正确"));
    }

    @PostMapping("/categories")
    @Operation(summary = "新增菜单分类",
            description = "管理员接口。需先在“管理菜单”输入管理员密码验证；创建一个最多 40 个字符的分类并追加到菜单顺序末尾，分类名称必须唯一。")
    @SecurityRequirement(name = "AdminApiKey")
    ApiResponse<Category> addCategory(
            @Parameter(description = "config/application-admin-secret.yml 中配置的管理员密码。", required = true)
            @RequestHeader("X-Admin-Key") String key,
            @Valid @RequestBody CategoryRequest request) {
        requireAdmin(key);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM menu_category WHERE name = ?", Integer.class, request.name()) > 0) {
            throw new IllegalArgumentException("该分类已存在");
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO menu_category(name, position) VALUES (?, ?)", new String[]{"ID"});
            statement.setString(1, request.name());
            statement.setInt(2, jdbc.queryForObject("SELECT COALESCE(MAX(position), -1) + 1 FROM menu_category", Integer.class));
            return statement;
        }, keyHolder);
        return ApiResponse.ok(new Category(keyHolder.getKey().longValue(), request.name()));
    }

    @DeleteMapping("/categories/{id}")
    @Operation(summary = "删除菜单分类",
            description = "管理员接口。只能删除当前没有关联菜品的分类；若分类仍有菜品，接口返回 400 并提示先删除菜品。")
    @SecurityRequirement(name = "AdminApiKey")
    ApiResponse<Void> deleteCategory(
            @Parameter(description = "config/application-admin-secret.yml 中配置的管理员密码。", required = true) @RequestHeader("X-Admin-Key") String key,
            @Parameter(description = "要删除的分类 ID。", required = true) @PathVariable long id) {
        requireAdmin(key);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM menu_dish WHERE category_id = ?", Integer.class, id) > 0) {
            throw new IllegalArgumentException("请先删除该分类下的菜品");
        }
        if (jdbc.update("DELETE FROM menu_category WHERE id = ?", id) == 0) {
            throw new IllegalArgumentException("分类不存在");
        }
        return ApiResponse.ok(null);
    }

    @PostMapping("/dishes")
    @Operation(summary = "新增菜单菜品",
            description = "管理员接口。需先在“管理菜单”输入管理员密码验证；创建菜品并关联已有分类，图片可使用 HTTP/HTTPS 链接或 /uploads/... 站内路径，食材和做法分别为字符串数组。")
    @SecurityRequirement(name = "AdminApiKey")
    ApiResponse<Dish> addDish(
            @Parameter(description = "config/application-admin-secret.yml 中配置的管理员密码。", required = true)
            @RequestHeader("X-Admin-Key") String key,
            @Valid @RequestBody DishRequest request) {
        requireAdmin(key);
        String category = jdbc.query("SELECT name FROM menu_category WHERE id = ?", rs -> rs.next() ? rs.getString(1) : null,
                request.categoryId());
        if (category == null) throw new IllegalArgumentException("请选择有效分类");
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO menu_dish(category_id, name, description, image_url, cooking_time, difficulty, "
                            + "ingredients_json, steps_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"ID"});
            statement.setLong(1, request.categoryId());
            statement.setString(2, request.name().trim());
            statement.setString(3, value(request.description()));
            statement.setString(4, safeImageUrl(request.imageUrl()));
            statement.setString(5, value(request.cookingTime()));
            statement.setString(6, value(request.difficulty()));
            statement.setString(7, writeList(request.ingredients()));
            statement.setString(8, writeList(request.steps()));
            return statement;
        }, keyHolder);
        long id = keyHolder.getKey().longValue();
        return ApiResponse.ok(new Dish(id, request.categoryId(), category, request.name().trim(),
                value(request.description()), safeImageUrl(request.imageUrl()),
                value(request.cookingTime()), value(request.difficulty()), request.ingredients(), request.steps()));
    }

    @DeleteMapping("/dishes/{id}")
    @Operation(summary = "删除菜单菜品",
            description = "管理员接口。按菜品 ID 永久删除该菜品；已提交订单中的菜名和份数快照不受影响。")
    @SecurityRequirement(name = "AdminApiKey")
    ApiResponse<Void> deleteDish(
            @Parameter(description = "config/application-admin-secret.yml 中配置的管理员密码。", required = true) @RequestHeader("X-Admin-Key") String key,
            @Parameter(description = "要删除的菜品 ID。", required = true) @PathVariable long id) {
        requireAdmin(key);
        if (jdbc.update("DELETE FROM menu_dish WHERE id = ?", id) == 0) {
            throw new IllegalArgumentException("菜品不存在");
        }
        return ApiResponse.ok(null);
    }

    @PostMapping(value = "/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传菜品图片",
            description = "管理员接口。以 multipart/form-data 上传字段名为 file 的 JPG、PNG 或 WebP 图片，文件大小不超过 5 MB。成功返回可直接用于菜品 imageUrl 的站内相对路径。")
    @SecurityRequirement(name = "AdminApiKey")
    ApiResponse<String> upload(
            @Parameter(description = "config/application-admin-secret.yml 中配置的管理员密码。", required = true) @RequestHeader("X-Admin-Key") String key,
            @Parameter(description = "菜品图片文件，multipart/form-data 字段名为 file。", required = true)
            @RequestParam("file") MultipartFile file) {
        requireAdmin(key);
        if (file.isEmpty()) throw new IllegalArgumentException("请选择图片");
        if (file.getSize() > 5 * 1024 * 1024L) throw new IllegalArgumentException("图片不能超过 5MB");
        String extension = switch (String.valueOf(file.getContentType())) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> throw new IllegalArgumentException("仅支持 JPG、PNG、WebP 图片");
        };
        try {
            Path directory = Paths.get(uploadDirectory).toAbsolutePath().normalize();
            Files.createDirectories(directory);
            String filename = UUID.randomUUID().toString().replace("-", "") + extension;
            Files.copy(file.getInputStream(), directory.resolve(filename));
            return ApiResponse.ok("/uploads/" + filename);
        } catch (IOException e) {
            throw new IllegalStateException("图片保存失败", e);
        }
    }

    @PostMapping("/orders")
    @Operation(summary = "提交顾客订单",
            description = "公开接口。根据当前有效菜品 ID 和数量创建待制作订单，不涉及价格或支付。每单最多 30 种菜品，每种最多 50 份。成功返回订单号。")
    @Transactional
    ApiResponse<OrderReceipt> createOrder(@Valid @RequestBody OrderRequest request) {
        if (request.items().size() > 30) throw new IllegalArgumentException("每笔订单最多 30 种菜品");
        List<OrderLine> lines = new ArrayList<>();
        for (OrderItem item : request.items()) {
            DishRow dish = jdbc.query("SELECT id, name FROM menu_dish WHERE id = ?",
                    rs -> rs.next() ? new DishRow(rs.getLong("id"), rs.getString("name")) : null,
                    item.dishId());
            if (dish == null) throw new IllegalArgumentException("有菜品已下架，请刷新菜单");
            lines.add(new OrderLine(dish.id(), dish.name(), item.quantity()));
        }
        return ApiResponse.ok(storeOrder(lines));
    }

    private OrderReceipt storeOrder(List<OrderLine> lines) {
        String orderNo = OffsetDateTime.now().format(DateTimeFormatter.ofPattern("MMddHHmmss"))
                + String.format("%04d", RANDOM.nextInt(10_000));
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO menu_order(order_no, status) VALUES (?, '待制作')", new String[]{"ID"});
            statement.setString(1, orderNo);
            return statement;
        }, keyHolder);
        long id = keyHolder.getKey().longValue();
        insertOrderItems(id, lines);
        return new OrderReceipt(orderNo);
    }

    private void insertOrderItems(long orderId, List<OrderLine> lines) {
        for (OrderLine line : lines) {
            jdbc.update("INSERT INTO menu_order_item(order_id, dish_id, dish_name, quantity) VALUES (?, ?, ?, ?)",
                    orderId, line.dishId(), line.name(), line.quantity());
        }
    }

    @GetMapping("/admin/orders")
    @Operation(summary = "查询最近订单",
            description = "管理员接口。按创建时间倒序返回最近 100 笔订单，包含订单号、状态、创建时间及每种菜品的下单份数。")
    @SecurityRequirement(name = "AdminApiKey")
    List<OrderView> orders(@RequestHeader("X-Admin-Key") String key) {
        requireAdmin(key);
        List<OrderView> orders = jdbc.query(
                "SELECT id, order_no, status, created_at FROM menu_order ORDER BY id DESC LIMIT 100",
                (rs, row) -> new OrderView(rs.getLong("id"), rs.getString("order_no"), rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant().toString(), new ArrayList<>()));
        for (OrderView order : orders) {
            List<OrderLine> lines = jdbc.query(
                    "SELECT dish_id, dish_name, quantity FROM menu_order_item WHERE order_id = ? ORDER BY id",
                    (rs, row) -> new OrderLine(rs.getObject("dish_id", Long.class), rs.getString("dish_name"),
                            rs.getInt("quantity")),
                    order.id());
            order.items().addAll(lines);
        }
        return orders;
    }

    @PostMapping("/admin/orders/{id}/complete")
    @Operation(summary = "将订单标记为完成",
            description = "管理员接口。仅允许将待制作订单更新为已完成；订单不存在或已处理时返回错误。")
    @SecurityRequirement(name = "AdminApiKey")
    ApiResponse<Void> completeOrder(
            @Parameter(description = "config/application-admin-secret.yml 中配置的管理员密码。", required = true) @RequestHeader("X-Admin-Key") String key,
            @Parameter(description = "要完成的订单数据库 ID。", required = true) @PathVariable long id) {
        requireAdmin(key);
        if (jdbc.update("UPDATE menu_order SET status = '已完成' WHERE id = ? AND status = '待制作'", id) == 0) {
            throw new IllegalArgumentException("订单不存在或已处理");
        }
        return ApiResponse.ok(null);
    }

    private DailyBoard dailyBoard(LocalDate date) {
        mergeDailyOrders(date);
        return new DailyBoard(date.toString(), dailySelection(date), ordersInDay(date));
    }

    private DailyOrderHeader mergeDailyOrders(LocalDate date) {
        OffsetDateTime start = date.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        OffsetDateTime end = date.plusDays(1).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        List<DailyOrderHeader> orders = jdbc.query(
                "SELECT id, order_no, status FROM menu_order WHERE created_at >= ? AND created_at < ? ORDER BY id",
                (rs, row) -> new DailyOrderHeader(rs.getLong("id"), rs.getString("order_no"), rs.getString("status")),
                start, end);
        if (orders.isEmpty()) return null;

        List<OrderLine> existingLines = new ArrayList<>();
        for (DailyOrderHeader order : orders) existingLines.addAll(orderItems(order.id()));
        List<OrderLine> mergedLines = mergeOrderLines(existingLines);
        String mergedStatus = orders.stream().anyMatch(order -> "待制作".equals(order.status()))
                ? "待制作" : "已完成";
        DailyOrderHeader primary = orders.get(0);
        boolean changed = orders.size() > 1 || !existingLines.equals(mergedLines)
                || !primary.status().equals(mergedStatus);
        if (changed) {
            for (DailyOrderHeader order : orders) {
                jdbc.update("DELETE FROM menu_order_item WHERE order_id = ?", order.id());
            }
            insertOrderItems(primary.id(), mergedLines);
            for (int index = 1; index < orders.size(); index++) {
                jdbc.update("DELETE FROM menu_order WHERE id = ?", orders.get(index).id());
            }
            jdbc.update("UPDATE menu_order SET status = ? WHERE id = ?", mergedStatus, primary.id());
        }
        return new DailyOrderHeader(primary.id(), primary.orderNo(), mergedStatus);
    }

    private List<OrderLine> orderItems(long orderId) {
        return jdbc.query(
                "SELECT dish_id, dish_name, quantity FROM menu_order_item WHERE order_id = ? ORDER BY id",
                (rs, row) -> new OrderLine(rs.getObject("dish_id", Long.class), rs.getString("dish_name"),
                        rs.getInt("quantity")),
                orderId);
    }

    private List<OrderLine> mergeOrderLines(List<OrderLine> lines) {
        Map<String, OrderLine> merged = new LinkedHashMap<>();
        for (OrderLine line : lines) {
            Long dishId = line.dishId();
            if (dishId == null) {
                List<Long> matches = jdbc.query("SELECT id FROM menu_dish WHERE name = ?",
                        (rs, row) -> rs.getLong("id"), line.name());
                if (matches.size() == 1) dishId = matches.get(0);
            }
            String key = dishId == null ? "name:" + line.name() : "dish:" + dishId;
            OrderLine previous = merged.get(key);
            merged.put(key, previous == null
                    ? new OrderLine(dishId, line.name(), line.quantity())
                    : new OrderLine(dishId, previous.name(), Math.addExact(previous.quantity(), line.quantity())));
        }
        return new ArrayList<>(merged.values());
    }

    private List<DailySelectionItem> dailySelection(LocalDate date) {
        return jdbc.query(
                "SELECT s.dish_id, d.name, c.name AS category, d.image_url, s.quantity "
                        + "FROM menu_daily_selection s JOIN menu_dish d ON d.id = s.dish_id "
                        + "JOIN menu_category c ON c.id = d.category_id "
                        + "WHERE s.selection_date = ? ORDER BY s.updated_at, s.dish_id",
                (rs, row) -> new DailySelectionItem(rs.getLong("dish_id"), rs.getString("name"),
                        rs.getString("category"), rs.getString("image_url"), rs.getInt("quantity")),
                Date.valueOf(date));
    }

    private int dailyQuantity(LocalDate date, long dishId) {
        return jdbc.query("SELECT quantity FROM menu_daily_selection WHERE selection_date = ? AND dish_id = ?",
                rs -> rs.next() ? rs.getInt("quantity") : 0, Date.valueOf(date), dishId);
    }

    private List<OrderView> ordersInDay(LocalDate date) {
        OffsetDateTime start = date.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        OffsetDateTime end = date.plusDays(1).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        List<OrderView> orders = jdbc.query(
                "SELECT id, order_no, status, created_at FROM menu_order "
                        + "WHERE created_at >= ? AND created_at < ? ORDER BY id DESC",
                (rs, row) -> new OrderView(rs.getLong("id"), rs.getString("order_no"), rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant().toString(), new ArrayList<>()),
                start, end);
        for (OrderView order : orders) {
            order.items().addAll(jdbc.query(
                    "SELECT dish_id, dish_name, quantity FROM menu_order_item WHERE order_id = ? ORDER BY id",
                    (rs, row) -> new OrderLine(rs.getObject("dish_id", Long.class), rs.getString("dish_name"),
                            rs.getInt("quantity")),
                    order.id()));
        }
        return orders;
    }

    private LocalDate businessDate() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    private void requireAdmin(String key) {
        if (adminPassword.isBlank()) throw new IllegalStateException("请配置 config/application-admin-secret.yml 中的 app.admin-password");
        if (!constantTimeEquals(adminPassword, key)) throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "请先通过管理密码验证");
    }

    static boolean constantTimeEquals(String expected, String provided) {
        return provided != null && MessageDigest.isEqual(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                provided.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private String safeImageUrl(String imageUrl) {
        String value = value(imageUrl).trim();
        if (!value.isEmpty() && !value.startsWith("/") && !value.startsWith("https://") && !value.startsWith("http://")) {
            throw new IllegalArgumentException("图片请使用 HTTPS/HTTP 链接或站内上传图片");
        }
        return value;
    }

    private String value(String text) {
        return text == null ? "" : text.trim();
    }

    private String writeList(List<String> list) {
        try {
            return objectMapper.writeValueAsString(list == null ? List.of() : list);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("菜谱数据格式无效", e);
        }
    }

    private List<String> readList(String json) {
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("数据库中的菜谱数据无效", e);
        }
    }

    @Schema(description = "菜单分类")
    record Category(@Schema(description = "分类 ID", example = "1") long id,
                    @Schema(description = "分类名称", example = "主食") String name) {}
    @Schema(description = "单道菜单菜品")
    record Dish(long id, long categoryId, String category, String name, String description,
                String imageUrl, String cookingTime, String difficulty,
                List<String> ingredients, List<String> steps) {}
    @Schema(description = "分类和菜品组成的完整菜单")
    record MenuResponse(List<Category> categories, List<Dish> dishes) {}
    @Schema(description = "上海时区当天的全站共享点单清单和已提交订单。")
    record DailyBoard(String date, List<DailySelectionItem> selection, List<OrderView> orders) {}
    @Schema(description = "全站共享待下单菜品及份数。")
    record DailySelectionItem(long dishId, String name, String category, String imageUrl, int quantity) {}
    @Schema(description = "统一接口响应包装")
    record ApiResponse<T>(boolean success, T data, String message) {
        static <T> ApiResponse<T> ok(T data) { return new ApiResponse<>(true, data, ""); }
        static <T> ApiResponse<T> error(String message) { return new ApiResponse<>(false, null, message); }
    }
    @Schema(description = "管理员登录请求")
    record PasswordRequest(@Schema(description = "config/application-admin-secret.yml 中配置的管理员密码。", example = "your-configured-password")
                           @NotBlank String password) {}
    @Schema(description = "新增分类请求")
    record CategoryRequest(@Schema(description = "唯一分类名称，最多 40 个字符。", example = "汤品")
                           @NotBlank @Size(max = 40) String name) {}
    @Schema(description = "新增菜品请求")
    record DishRequest(
            @Schema(description = "已存在分类的 ID。", example = "1") @Positive long categoryId,
            @Schema(description = "菜品名称，最多 80 个字符。", example = "鱼香肉丝")
            @NotBlank @Size(max = 80) String name,
            @Schema(description = "简短菜品介绍。", example = "咸甜微辣，经典下饭菜")
            @Size(max = 200) String description,
            @Schema(description = "HTTP/HTTPS 图片链接或本服务 /uploads/... 相对路径。")
            @Size(max = 1000) String imageUrl,
            @Schema(description = "预计制作时间。", example = "约 20 分钟")
            @Size(max = 40) String cookingTime,
            @Schema(description = "菜品标签或难度。", example = "招牌菜")
            @Size(max = 30) String difficulty,
            @Schema(description = "食材和用量的字符串数组。", example = "[\"猪里脊 200g\", \"青椒 1 个\"]")
            @Size(max = 50) List<@NotBlank @Size(max = 100) String> ingredients,
            @Schema(description = "按烹饪顺序排列的做法步骤。", example = "[\"食材洗净切好\", \"热锅翻炒至熟\"]")
            @Size(max = 100) List<@NotBlank @Size(max = 300) String> steps) {}
    @Schema(description = "顾客提交的购物车内容")
    record OrderRequest(
            @Schema(description = "本单菜品列表，不能为空且最多 30 种。")
            @NotEmpty @Size(max = 30) List<@Valid OrderItem> items) {}
    @Schema(description = "调整全站共享清单的数量。")
    record DailySelectionChange(
            @Schema(description = "数量变化，仅允许 1 或 -1。", example = "1")
            @Min(-1) @Max(1) int delta) {}
    @Schema(description = "购物车中的单道菜品")
    record OrderItem(@Schema(description = "菜单菜品 ID。", example = "1") @Positive long dishId,
                     @Schema(description = "购买份数，1 到 50。", example = "2") @Positive int quantity) {
        OrderItem {
            if (quantity > 50) throw new IllegalArgumentException("单道菜品最多点 50 份");
        }
    }
    @Schema(description = "订单提交成功后的回执")
    record OrderReceipt(String orderNo) {}
    @Schema(description = "提交共享清单后的订单号及更新后今日列表。")
    record DailyOrderReceipt(String orderNo, DailyBoard board) {}
    record DailyOrderHeader(long id, String orderNo, String status) {}
    record OrderLine(Long dishId, String name, int quantity) {}
    @Schema(description = "订单及其菜品快照")
    record OrderView(long id, String orderNo, String status, String createdAt,
                     List<OrderLine> items) {}
    record DishRow(long id, String name) {}
}
