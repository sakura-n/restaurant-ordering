# 炸廚房樣品点单

独立的微信内置浏览器友好型网页点单项目。Spring Boot 同源提供 H5、分类/菜品管理、订单和 AI 菜谱接口；菜单、订单和上传图片保存在服务端，访客之间共享同一份菜单。访客加入的菜品会进入全站共享的“我的订单”今日清单，各设备同步显示；同一天提交的订单会合并，并按菜品去重累计。当日订单可查看详情并修改。共享待下单清单和当日订单按中国标准时间每日 00:00 刷新。

点单页使用左侧大类筛选、右侧菜品列表；不设价格字段，也不显示“全部”分类。普通点单无需密码；新增/删除菜单、AI 菜谱、图片上传和管理员订单操作需在“管理菜单”中验证管理员密码。管理员还可通过 DeepSeek 获取菜品做法与食材建议。

## 零配置启动

需要 Java 21 和 Maven 3.9+。无需微信小程序 AppID/API 或外部数据库：

```bash
mvn spring-boot:run
```

访问 `http://localhost:8091`。默认使用 H2 文件数据库，首次启动会自动创建本地数据文件和主食、炒菜示例菜单；菜单和订单保存在 `data/menu`，上传图片保存在 `data/uploads`。也可用 `APP_DATA_DIR` 指定数据根目录。

管理员密码保存在 Git 忽略的 `config/application-admin-secret.yml`，可从 `config/application-admin-secret.example.yml` 复制模板并设置强密码。公开部署时需挂载该密钥文件到 `/app/config/application-admin-secret.yml`。DeepSeek 已默认配置为 `https://api.deepseek.com` 和 `deepseek-flash`；要启用 AI 菜谱，在 Git 忽略的 `config/application-secret.yml` 填入 API Key（可从 `config/application-secret.example.yml` 复制模板）。

构建可部署 JAR：

```bash
mvn clean package
java -jar target/restaurant-ordering-1.0.0.jar
```

Docker 部署（Compose 使用命名卷，容器重建后保留菜单、订单和图片）：

```bash
docker compose up -d --build
```

应用默认监听 `8091` 端口。Docker 容器的数据目录固定为 `/app/data`。部署到支持 Dockerfile 的云平台时，必须将持久化磁盘挂载到 `/app/data`；仅声明 Dockerfile 的 `VOLUME` 不代表平台已经创建持久卷。配置 HTTPS 域名后即可通过网址访问。不要把 `config/application-secret.yml`、`data/` 或其他本地凭据提交到 Git。

也可通过 Spring 标准环境变量连接 PostgreSQL：设置 `SPRING_DATASOURCE_URL`（例如 `jdbc:postgresql://主机:5432/数据库`）、`SPRING_DATASOURCE_USERNAME` 和 `SPRING_DATASOURCE_PASSWORD`。未设置时仍使用 H2。若从已有 H2 切换到空 PostgreSQL，旧菜单不会自动迁移；切换前需先迁移数据或继续挂载原 H2 数据卷。

### 帽子云部署

在[帽子云控制台](https://dash.maoziyun.com/)创建 **Web 应用**并连接本项目 Git 仓库，然后设置：

1. **构建设置**：构建类型选 `Dockerfile`，根目录选仓库根目录（如需填写路径则填 `.`），Dockerfile 路径填 `./Dockerfile`。
2. **资源**：新增持久卷并挂载到 `/app/data`；确认重部署时该卷仍绑定到同一路径。副本数保持为 `1`（H2 文件库不支持多个应用实例同时写入；使用 PostgreSQL 也按当前单实例模型运行）。
3. **配置/密钥**：新建密钥，添加 `application-admin-secret.yml` 并设置强密码，将其以单文件挂载到 `/app/config/application-admin-secret.yml`。DeepSeek Key 可选，使用时以 `application-secret.yml` 挂载到 `/app/config/application-secret.yml`。
4. **域名**：将应用域名绑定到 Web 应用组件，端口填 `8091`。保存并部署后，可用帽子云分配的 HTTPS 域名访问；需要自己的域名时，再按平台的域名与证书流程绑定。

参考：[构建设置](https://www.maoziyun.com/docs/deploy/build)、[配置/密钥](https://www.maoziyun.com/docs/app/config-secret)、[持久卷](https://www.maoziyun.com/docs/app/resource)、[应用域名](https://www.maoziyun.com/docs/app/domain)。

## 发布后在微信访问

1. 将本项目部署到有持久化磁盘的云主机或容器平台；公开发布前在未提交的 `config/application-admin-secret.yml` 设置强管理员密码。需要 AI 菜谱时，将 DeepSeek Key 放入未提交的 `config/application-secret.yml`。使用 H2 时，数据目录和图片目录必须挂载到 `/app/data` 的持久化卷，且仅运行一个应用实例。
2. 为网站配置自己的 HTTPS 域名，并通过 Nginx/Caddy 或云负载均衡将请求反向代理到应用的 `8091` 端口。确保代理支持 `/api/**`、`/uploads/**` 和静态文件，并正确透传 `Host`、`X-Forwarded-Proto`。
3. 从微信聊天中打开 `https://你的域名/` 即可访问。大陆服务器/域名按运营商要求完成 ICP 备案；若从小程序 `web-view` 内嵌打开，还需在小程序后台配置业务域名并按要求校验。微信内直接打开普通 HTTPS 网页链接不需要把 AI 密钥或管理密码配置在前端。

示例 Nginx 站点片段（证书配置由部署环境提供）：

```nginx
server {
    listen 443 ssl;
    server_name menu.example.com;

    location / {
        proxy_pass http://127.0.0.1:8091;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    }
}
```

正式发布前请配置 HTTPS、强管理密码、持久化备份和监控。当前版本提供点单与订单记录，不包含在线支付、配送和消息推送。
