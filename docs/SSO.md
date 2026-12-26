# FlowOA 单点登录演示

在本机运行 FlowOA、Keycloak 和员工服务门户。从 OA 进入统一认证，输入一次密码即可访问两个应用。退出任一应用后，另一个应用在下一次请求时也会要求登录。

## 启动与停止

准备 JDK 21。在 IDE 直接运行 [FlowOaApplication](../src/main/java/com/example/flowoa/FlowOaApplication.java)，或从仓库根目录选择一种常规启动方式。

| 环境 | 命令 |
| --- | --- |
| macOS / Linux | `sh ./mvnw spring-boot:run` |
| Windows PowerShell | `.\mvnw.cmd spring-boot:run` |
| 已有打包产物 | `java -jar target/flowoa-1.0.0.jar` |

打开 [FlowOA 登录页](http://127.0.0.1:8090/login)。普通登录可以立即使用。认证服务在后台准备，页面会自动启用「统一身份认证」，无需刷新。两种登录方式读写同一份 `data/flowoa.mv.db`。建议始终从同一个工作目录启动，避免相对路径指向其他数据库。

[本地服务管理器](../src/main/java/com/example/flowoa/sso/LocalSsoServices.java) 在 OA 就绪后启动 Keycloak 和独立的门户 JVM。第一次需联网下载 Keycloak 26.8.4（约 166 MiB）并校验 SHA-256，后续使用 `~/.cache/flowoa-sso/local/` 中的缓存。门户和认证配置随 OA 一起打包。无需 Docker、单独构建门户或手动运行认证脚本。

在 IDE 停止项目或在终端按 Ctrl+C，OA 会关闭本次启动的门户与认证中心。OA 业务数据保留，Keycloak 使用内存存储，重启后需要重新登录。

macOS 也可以双击 [start-sso.command](../start-sso.command) 打开同一个 OA 入口。若已经运行，快捷方式只打开浏览器。使用快捷方式启动的项目也可通过 `./start-sso.sh stop` 停止。

| 服务 | 本机入口 | 用途 |
| --- | --- | --- |
| FlowOA | [127.0.0.1:8090](http://127.0.0.1:8090/login) | 保留员工账号密码登录，增加「统一身份认证」 |
| Keycloak | [127.0.0.1:18080](http://127.0.0.1:18080/realms/flowoa/.well-known/openid-configuration) | 身份认证、授权码签发和会话管理，链接为协议发现文档 |
| 员工服务门户 | [localhost:18092](http://localhost:18092/) | 查看本人档案、下载电子名片，独立进程和会话 |

浏览器访问门户时请保留 `localhost`，OA 的统一认证回调使用 `127.0.0.1`。两个应用用不同主机名隔离会话 Cookie。从 `localhost:8090/login` 点击统一认证也会自动切换到正确的回调主机。

## 演示账号

| 统一认证账号 | 初始密码 | 预期结果 |
| --- | --- | --- |
| `zhangwei` | `123456` | 张伟，普通员工。可进入工作台，不能进入管理后台 |
| `manager` | `manager123` | 周启航，部门经理。可处理本部门审批 |
| `admin` | `admin123` | 陈明远，系统管理员。可访问管理后台和登录审计 |
| `visitor` | `visitor123` | 仅在认证中心存在，两个应用均拒绝访问 |

前三个账号的 OA 本地初始密码与上表一致。为保护已修改密码的账号，文件库中只有仍使用预置密码、已启用且无需强制改密的演示员工可使用对应的统一身份。修改本地密码后，原有公开演示凭据无法继续登录该员工账号。其他 [OA 演示账号](../README.md#演示账号) 仍可使用本地密码登录。

## 现场走一遍

1. 打开 OA，点击「统一身份认证」。在认证中心用 `zhangwei` 登录，回到工作台。进入个人中心可看到登录方式为「统一身份认证」。
2. 在工作台姓名旁或「应用中心 → 个人设置」打开「员工服务门户」。新标签页直接显示张伟的名片，点击「下载电子名片」可取得 `.vcf` 文件。
3. 保留两个标签页，从门户退出，再刷新原 OA 工作台。OA 会回到登录页。再次登录后，从 OA 退出并刷新门户，门户也会进入认证页。
4. 如需对照，在全新的浏览器会话中直接填写 OA 账号密码，点「进入工作台」。独立打开门户时，仍需到认证中心登录。

![OA 同一登录页提供本地密码和统一身份认证](screenshots/sso-login.png)

![Keycloak 中文统一身份认证页面](screenshots/sso-keycloak.png)

![个人中心的登录方式显示为统一身份认证](screenshots/sso-profile.png)

![员工服务门户展示当前员工的名片](screenshots/sso-portal.png)

### 异常与权限验证

| 操作 | 检查结果 |
| --- | --- |
| 用 `visitor` 统一登录 | OA 拒绝访问。点「切换统一身份账号」，若认证中心显示上次账号，点「更换账号」输入其他账号 |
| 分别用 `zhangwei` 和 `admin` 访问 [管理后台](http://127.0.0.1:8090/manage) | 普通员工返回 403，管理员可以进入 |
| 仅在下方隔离的内存库中，用另一浏览器会话的管理员停用张伟，再刷新张伟已登录的 OA 和门户 | OA 会话失效，门户页面和名片下载都返回 403。演示后恢复账号或重启 |
| 仅携带 OA 登录 Cookie 请求 `GET /api/sso/me` | 返回 401，要求门户的访问令牌 |
| 查看管理后台的审计日志 | 统一认证登录记录标明「通过统一身份认证登录」 |

## 认证流程

```mermaid
sequenceDiagram
    actor User as 员工
    participant OA as FlowOA
    participant IdP as Keycloak
    participant Portal as 员工服务门户
    User->>OA: 选择统一身份认证
    OA-->>User: 跳转至认证中心
    User->>IdP: 输入统一认证账号和密码
    IdP-->>OA: 浏览器携授权码回调
    OA->>IdP: 使用授权码和 PKCE 校验值换取令牌
    OA->>OA: 核对身份绑定、账号状态及本地角色
    OA-->>User: 建立 OA 会话，显示工作台
    User->>Portal: 打开员工服务门户
    Portal-->>User: 发起门户自己的授权请求
    User->>IdP: 浏览器携带认证中心会话
    IdP-->>Portal: 免输密码，浏览器携新授权码回调
    Portal->>IdP: 换取门户的令牌
    Portal->>OA: 携带访问令牌请求本人资料
    OA-->>Portal: 返回当前员工名片字段
    Portal-->>User: 显示个人名片
    User->>OA: 统一退出
    OA-->>IdP: 浏览器发起结束会话请求
    IdP->>Portal: 后台通知注销关联会话
```

- **认证**　[Keycloak 配置](../src/main/resources/sso/flowoa-realm.json) 在启动时[导入](https://www.keycloak.org/server/importExport)。两个独立的 OIDC 客户端 `flow-oa` 和 `flow-portal` 都使用授权码模式与 PKCE S256，拥有独立的回调地址和随机生成的客户端密钥。
- **员工绑定**　[登录处理](../src/main/java/com/example/flowoa/security/SsoLogin.java) 根据[签发方和主体标识](https://openid.net/specs/openid-connect-core-1_0.html#ClaimStability)（`iss`、`sub`）匹配[演示绑定表](../src/main/resources/application-demo.yml)。权限来自 OA 员工档案。外部账号名、邮箱和外部角色不能授予本地权限。
- **门户访问**　[员工服务门户](../src/main/java/com/example/flowportal) 在服务端使用访问令牌调用 [OA 本人资料接口](../src/main/java/com/example/flowoa/web/PortalProfileController.java)。OA 使用 [Spring Security JWT 校验](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)，校验签名、有效期、签发方及受众 `flow-oa`，再检查 `azp` 为 `flow-portal`。每次打开名片或下载文件都重新查询员工状态。
- **退出**　两个应用使用 [Spring Security OIDC 单点登出](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/logout.html)。当前应用结束本地会话，Keycloak 通过后端通知使另一个应用的关联会话失效。已打开页面的内容在刷新或下一次请求时更新。纯本地登录只退出 OA。

## 运行范围与排错

自动启动仅在默认本地 `demo` 环境、回环地址 `127.0.0.1`、默认 H2 文件库或演示内存库生效。测试、MySQL、生产环境和对外监听的实例均不启用本地认证中心。用 `OA_SSO_ENABLED=false` 可关闭自动启动和统一认证入口。

- 本机同一用户一次运行一套受管认证服务。若旧版演示仍在运行，先在其终端按 Ctrl+C，再启动新版 OA。
- [查看状态](http://127.0.0.1:8090/login/sso-status) 返回 `starting`、`ready` 或 `off`。首次下载较慢时可以先用本地密码登录。
- 端口占用、下载失败或配套进程退出时，OA 继续提供密码登录。系统不会接管占用端口的其他进程。先检查 OA 控制台以及 `~/.cache/flowoa-sso/local/` 下的 `keycloak.log` 和 `portal.log`，排除故障后重启 OA。
- 端口可用环境变量调整。下例同时更改 OA、认证中心及门户端口，回调和退出地址随之更新。

```bash
SERVER_PORT=8190 SSO_IDP_PORT=18180 SSO_PORTAL_PORT=18192 sh ./mvnw spring-boot:run
```

## 自动化验证

在启动 OA 后另开终端，准备 Node.js 和 Chrome。可用 `CHROME_PATH` 指定 Chromium 可执行文件。默认测试会依次验证五种角色的本地登录、三名已绑定员工的统一登录和未绑定账号的拒绝路径，会产生登录审计记录，不会停用员工。若自定义端口，测试时设置 `SSO_OA_PORT` 为实际 OA 端口，并传入相同的 `SSO_IDP_PORT` 和 `SSO_PORTAL_PORT`。

```bash
npm install --prefix .tools/browser --no-save --package-lock=false playwright-core
export NODE_PATH="$PWD/.tools/browser/node_modules"
node src/test/browser/sso.cjs
```

**停用员工测试只在临时内存库中运行。** 先停止默认实例，再用下面的命令启动隔离环境。此时 OA 使用 18090，退出后测试数据清空。

```bash
sh ./mvnw spring-boot:run -Dspring-boot.run.profiles=demo,sso
```

在已设置 `NODE_PATH` 的终端执行 `SSO_OA_PORT=18090 SSO_TEST_DISABLE=1 node src/test/browser/sso.cjs`。测试会先核对内存库标记与待交接事项，验证 OA、门户和名片下载都拒绝停用账号，结束时恢复该账号。

## 部署边界

本地 Keycloak 使用 HTTP、内存库与公开的演示账号。请勿对外暴露演示端口或导入真实员工资料。正式部署需配置 HTTPS、可信身份源、受管密钥、持久化账号绑定和生命周期管理，移除演示账号与开发模式，并验证实际域名下的回调与单点退出。
