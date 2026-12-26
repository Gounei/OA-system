# FlowOA 单点登录演示

在本机运行 FlowOA、Keycloak 和员工服务门户。首次从 OA 进入统一认证，输入一次密码即可访问两个应用。退出任一应用后，另一个应用在下一次请求时也会要求登录。

## 一键启动

准备 JDK 21 和 Bash、curl、unzip、OpenSSL。macOS 可双击仓库根目录的 [start-sso.command](../start-sso.command)，启动后自动打开登录页。macOS 和 Linux 也可在仓库根目录运行下列命令。

```bash
./start-sso.sh
```

脚本优先使用本机 Maven，找不到时使用项目自带的 Maven Wrapper。首次启动需联网下载 Keycloak 26.8.4 和缺少的 Maven 依赖。脚本校验下载包的 SHA-256，之后复用缓存。无需 Docker、外部身份服务、MySQL 或 Redis。演示前建议在同一台电脑和同一份仓库先完整启动一次。

看到终端打印登录地址后，打开 [FlowOA 登录页](http://127.0.0.1:18090/login)。保留终端窗口。按 Ctrl+C 或在另一个终端执行 `./start-sso.sh stop` 可停止三个服务。重启后演示库、会话和上传文件会重置，普通启动的 `data/flowoa.mv.db` 保持不变。

| 服务 | 本机入口 | 用途 |
| --- | --- | --- |
| FlowOA | [127.0.0.1:18090](http://127.0.0.1:18090/login) | 保留员工账号密码登录，增加「统一身份认证」 |
| Keycloak | [127.0.0.1:18080](http://127.0.0.1:18080/realms/flowoa/.well-known/openid-configuration) | 身份认证、授权码签发和会话管理，链接为协议发现文档 |
| 员工服务门户 | [localhost:18092](http://localhost:18092/) | 查看本人档案、下载电子名片，独立进程和会话 |

**浏览器设置**　OA 使用 `127.0.0.1`，门户使用 `localhost`。请保留脚本给出的主机名，两端用同一浏览器配置打开。若同时运行普通版 OA，建议给演示单独使用一个无痕窗口。不同端口下同名的会话 Cookie 可能相互覆盖。

## 演示账号

| 统一认证账号 | 初始密码 | 预期结果 |
| --- | --- | --- |
| `zhangwei` | `123456` | 张伟，普通员工。可进入工作台，不能进入管理后台 |
| `manager` | `manager123` | 周启航，部门经理。可处理本部门审批 |
| `admin` | `admin123` | 陈明远，系统管理员。可访问管理后台和登录审计 |
| `visitor` | `visitor123` | 仅在认证中心存在，两个应用均拒绝访问 |

前三个账号的 OA 本地初始密码与上表一致，两套密码分别管理。个人中心修改本地密码不会修改 Keycloak 密码。其他 [OA 演示账号](../README.md#演示账号) 仍可使用本地密码登录。

## 现场走一遍

1. 打开 OA，点击「统一身份认证」。在认证中心用 `zhangwei` 登录，回到工作台。进入个人中心可看到登录方式为「统一身份认证」。
2. 在工作台姓名旁或「应用中心 → 个人设置」打开「员工服务门户」。新标签页直接显示张伟的名片，点击「下载电子名片」可取得 `.vcf` 文件。
3. 保留两个标签页，从门户退出，再刷新原 OA 工作台。OA 会回到登录页。再次登录后，从 OA 退出并刷新门户，门户也会进入认证页。
4. 如需对照，在全新的浏览器会话中直接填写 OA 账号密码，点「进入工作台」。独立打开门户时，仍需到认证中心登录。

![OA 同一登录页提供本地密码和统一身份认证](screenshots/sso-login.png)

![Keycloak 中文统一身份认证页面](screenshots/sso-keycloak.png)

![员工服务门户展示当前员工的名片](screenshots/sso-portal.png)

### 异常与权限验证

| 操作 | 检查结果 |
| --- | --- |
| 用 `visitor` 统一登录 | OA 拒绝访问。点「切换统一身份账号」，若认证中心显示上次账号，点「更换账号」输入其他账号 |
| 分别用 `zhangwei` 和 `admin` 访问 [管理后台](http://127.0.0.1:18090/manage) | 普通员工返回 403，管理员可以进入 |
| 在独立浏览器会话中用管理员停用张伟，再刷新张伟已登录的 OA 和门户 | OA 会话失效，门户页面和名片下载都返回 403。演示后恢复账号或重启 |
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

- **认证**　[Keycloak 配置](../sso/flowoa-realm.json) 在启动时[导入](https://www.keycloak.org/server/importExport)。两个独立的 OIDC 客户端 `flow-oa` 和 `flow-portal` 都使用授权码模式与 PKCE S256，拥有独立的回调地址和随机生成的客户端密钥。
- **员工绑定**　[登录处理](../src/main/java/com/example/flowoa/security/SsoLogin.java) 根据[签发方和主体标识](https://openid.net/specs/openid-connect-core-1_0.html#ClaimStability)（`iss`、`sub`）匹配[演示绑定表](../src/main/resources/application-sso.yml)。权限来自 OA 员工档案。外部账号名、邮箱和外部角色不能授予本地权限。
- **门户访问**　[员工服务门户](../sso/portal) 在服务端使用访问令牌调用 [OA 本人资料接口](../src/main/java/com/example/flowoa/web/PortalProfileController.java)。OA 使用 [Spring Security JWT 校验](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)，校验签名、有效期、签发方及受众 `flow-oa`，再检查 `azp` 为 `flow-portal`。每次打开名片或下载文件都重新查询员工状态。
- **退出**　两个应用使用 [Spring Security OIDC 单点登出](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/logout.html)。当前应用结束本地会话，Keycloak 通过后端通知使另一个应用的关联会话失效。已打开页面的内容在刷新或下一次请求时更新。纯本地登录只退出 OA。

## 排错和自动化验证

若端口已被占用，先停止上一轮演示，再指定三个不同端口。认证回调和退出地址会同步调整。

```bash
SSO_IDP_PORT=18180 SSO_OA_PORT=18190 SSO_PORTAL_PORT=18192 ./start-sso.sh
```

启动失败时，检查 `logs/sso/` 中的 `build.log`、`keycloak.log`、`oa.log` 和 `portal.log`。脚本将 Keycloak 缓存放在 `~/.cache/flowoa-sso/`，按工作目录隔离。普通启动仅使用原有登录页，可按 [README 快速开始](../README.md#快速开始) 操作。

自动化验证需在启动演示后另开终端。准备 Node.js 和 Chrome，或用 `CHROME_PATH` 指定 Chromium 可执行文件。若使用自定义端口，测试也需传入同一组端口变量。

```bash
npm install --prefix .tools/browser --no-save --package-lock=false playwright-core
export NODE_PATH="$PWD/.tools/browser/node_modules"
node src/test/browser/sso.cjs
```

在全新演示库中可执行 `SSO_TEST_DISABLE=1 node src/test/browser/sso.cjs`，额外验证停用员工后的访问拦截。测试会检查演示标记和待交接事项，结束时恢复张伟的账号。员工绑定与普通登录的单元和集成测试可单独运行 `sh ./mvnw -Dtest=SsoLoginTests,SessionTests test`。

## 部署边界

此启动器只用于本机演示。服务监听回环地址，使用 HTTP、内存库与公开的演示账号。请勿对外暴露端口或导入真实员工资料。正式部署需另行配置 HTTPS、可信身份源、受管密钥、持久化账号绑定与生命周期管理，移除演示账号和开发模式，并验证实际域名下的回调与单点退出。
