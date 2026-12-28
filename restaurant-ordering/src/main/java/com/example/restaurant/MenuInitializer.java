package com.example.restaurant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

@Component
class MenuInitializer implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    MenuInitializer(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM menu_category", Integer.class) != 0) return;
        long rice = category("主食", 0);
        long stirFry = category("炒菜", 1);
        dish(rice, "扬州炒饭", "粒粒分明，鲜香入味", "人气推荐", "约 15 分钟",
                "https://images.unsplash.com/photo-1603133872878-684f208fb84b?auto=format&fit=crop&w=900&q=85",
                List.of("米饭 1 碗", "鸡蛋 2 个", "虾仁 6 只", "胡萝卜丁 30g", "青豆 30g", "葱花少许"),
                List.of("虾仁洗净沥干，胡萝卜切丁，鸡蛋打散备用。", "热锅倒油，倒入蛋液快速炒散，盛出备用。",
                        "加入虾仁、胡萝卜丁和青豆翻炒至熟。", "倒入米饭炒散，加入适量盐调味，撒上葱花即可。"));
        dish(rice, "香菇鸡肉焖饭", "一锅焖出浓浓家的味道", "", "约 35 分钟",
                "https://images.unsplash.com/photo-1512058564366-18510be2db19?auto=format&fit=crop&w=900&q=85",
                List.of("大米 200g", "鸡腿肉 150g", "香菇 4 朵", "生抽 1 勺", "蚝油 1 勺"),
                List.of("大米淘洗后浸泡 15 分钟。", "鸡肉切块，香菇切片，用生抽和蚝油腌制 10 分钟。",
                        "将米和水放入锅中，铺上鸡肉和香菇。", "煮熟后焖 5 分钟，拌匀即可。"));
        dish(rice, "番茄鸡蛋面", "酸甜开胃，热乎又满足", "", "约 12 分钟",
                "https://images.unsplash.com/photo-1569718212165-3a8278d5f624?auto=format&fit=crop&w=900&q=85",
                List.of("面条 1 人份", "番茄 2 个", "鸡蛋 2 个", "小葱少许"),
                List.of("番茄切块，鸡蛋打散炒熟盛出。", "少油炒软番茄，加一碗水煮开。",
                        "放入面条煮熟，加入鸡蛋和适量盐调味。", "撒上葱花即可出锅。"));
        dish(stirFry, "鱼香肉丝", "咸甜微辣，经典下饭菜", "招牌菜", "约 20 分钟",
                "https://images.unsplash.com/photo-1547592180-85f173990554?auto=format&fit=crop&w=900&q=85",
                List.of("猪里脊 200g", "木耳 50g", "胡萝卜半根", "青椒 1 个", "豆瓣酱 1 勺", "醋 1 勺"),
                List.of("里脊肉切丝，加淀粉、生抽抓匀腌制。", "木耳、胡萝卜、青椒切丝，调好鱼香汁。",
                        "热锅炒散肉丝，盛出备用。", "炒香豆瓣酱，加入配菜和肉丝翻炒，倒入鱼香汁收汁即可。"));
        dish(stirFry, "宫保鸡丁", "鸡肉滑嫩，花生香脆", "", "约 25 分钟",
                "https://images.unsplash.com/photo-1603133872878-684f208fb84b?auto=format&fit=crop&w=900&q=85",
                List.of("鸡腿肉 250g", "花生米 50g", "黄瓜半根", "干辣椒 5 个", "葱姜蒜少许"),
                List.of("鸡肉切丁，用料酒、生抽和淀粉腌制。", "黄瓜切丁，调好宫保汁，花生米炒香备用。",
                        "热锅炒香干辣椒和葱姜蒜，加入鸡丁炒至变色。", "加入黄瓜丁和宫保汁翻炒，出锅前拌入花生米。"));
        dish(stirFry, "蒜蓉西兰花", "清爽脆嫩，蒜香十足", "", "约 10 分钟",
                "https://images.unsplash.com/photo-1512621776951-a57141f2eefd?auto=format&fit=crop&w=900&q=85",
                List.of("西兰花 1 颗", "大蒜 4 瓣", "盐适量", "蚝油半勺"),
                List.of("西兰花掰成小朵，盐水浸泡后洗净。", "烧开水加少许盐，西兰花焯水 1 分钟后捞出。",
                        "热锅炒香蒜末，倒入西兰花翻炒。", "加入蚝油和少许盐，炒匀即可。"));
    }

    private long category(String name, int position) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO menu_category(name, position) VALUES (?, ?)", new String[]{"ID"});
            statement.setString(1, name);
            statement.setInt(2, position);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    private void dish(long categoryId, String name, String description, String badge, String cookingTime,
                      String image, List<String> ingredients, List<String> steps) {
        try {
            jdbc.update("INSERT INTO menu_dish(category_id, name, description, image_url, cooking_time, "
                            + "difficulty, ingredients_json, steps_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    categoryId, name, description, image, cookingTime, badge,
                    objectMapper.writeValueAsString(ingredients), objectMapper.writeValueAsString(steps));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无法加载初始菜单", e);
        }
    }
}
