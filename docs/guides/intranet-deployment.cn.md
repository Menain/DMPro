# CloudDM 独立出包部署与元数据库上线方案

> 适用：把当前仓库（`open-cdm`，主版本 `4.2.2`，产品版本 `v1.0.1`）作为一个独立产品包部署到公司内网服务器，
> 并把元数据库迁移到线上。
> 本文所有命令与配置项均对应当前代码实现，不是通用模板。

---

## 一、先明确三个结论

在动手之前，有三点会决定后面所有步骤的形态，先说清楚：

**1. 前后端不分开部署。** 前端构建产物（`frontend/dist/templates`）由 Gradle 模块 `cgdm-web` 打进
`clouddm-js.jar`，随 `boot-alone` / `boot-console` 的依赖一起落到安装包的 `libs/` 目录。后端通过
`spring.web.resources.static-locations=classpath:/templates` 直接托管页面。**不需要单独起 nginx 托静态文件，
也不需要单独部署 Node 服务。**

**2. 表结构不靠手工 SQL 同步。** 全部表结构和内置数据由 99 个 Java Flyway 迁移脚本
（`boot-initialization/.../component/scripts/V*.java`）在启动时自动执行，追踪表是 `dm_update_history`（不是标准的
`flyway_schema_history`）。所以「需要同步哪些表结构」的正确答案是：**一处都不用人工建，交给程序跑**。你要做的是
准备一个空库 + 账号权限，然后走首次启动的初始化向导。

**3. 线上库有两种来路，选一种，不要混。** 要么空库让 Flyway 从零建（推荐），要么整库 `mysqldump` 连
`dm_update_history` 一起搬过去再清理业务数据。**最危险的错误做法**是手工导出表结构建到线上、却不写
`dm_update_history`——Flyway 会认为所有脚本都没跑过，从 `V202605070001` 重跑，而迁移链里大量 `ALTER TABLE`、
`RENAME TABLE`、非幂等 `INSERT` 会直接失败，库进入半残状态。

---

## 二、交付物与构建出包

### 2.1 构建产物

```bash
cd open-cdm/package
./package.sh --build
```

产物落在 `open-cdm/package/build/`：

| 文件 | 用途 |
|---|---|
| `clouddm-alone-<version>.tar.gz` | 单机版（控制台 + Sidecar + 内置驱动，一个进程） |
| `clouddm-console-<version>.tar.gz` | 集群版控制台 |
| `clouddm-sidecar-<version>.tar.gz` | 集群版执行节点 |

版本号取自 `backend/gradle.properties` 的 `cg.clouddm.main.version`（当前 `4.2.2`），可用环境变量
`CG_CLOUDDM_MAIN_VERSION` 覆盖。

内部实际执行的是：

```bash
backend/gradlew -Ptarget=all -Pprofile=output -PbuildFrontend=true \
  buildx local installDist tgz -x test --rerun-tasks --parallel --max-workers=8
```

其中 `-PbuildFrontend=true` 触发 `frontend/build.gradle` 的 `npmBuild`，即 `npm run build:release`。
**打包机会执行 `npm install`**，因此出包环境需要能访问 npm 源（或预先配好 `.npmrc` 私有源），且 Node 版本为 `22.22.1`。

### 2.2 包内结构

```text
cgdm/alone/
├── bin/                 # app.conf、catalina.sh、startup.sh、shutdown.sh、setenv.sh、plexus-classworlds
├── conf/                # alone.properties、logback.xml、java-security.properties、version、ssl/
├── libs/                # 全部依赖，含 clouddm-js.jar（前端）
├── plugins/             # ds-* / plus-* / inner-* 插件包
├── built-in-drivers/    # 内置 JDBC 驱动
├── tools/gh-ost/        # 无锁 DDL 工具（linux x86_64）
├── legal/
├── logs/  data/
└── LICENSE.txt
```

`bin/catalina.sh` 会以 `-Dapp.home=${APP_HOME}` 启动，`APP_HOME` 就是解压出来的这一层目录。
`bin/catalina-check.sh` 强制校验 **JDK ≥ 17**，低于该版本拒绝启动。

---

## 三、服务器前置条件

| 项 | 要求 | 依据 |
|---|---|---|
| JDK | 17 及以上 | `package/pkg/bin/catalina-check.sh` |
| MySQL | 8.0，库字符集必须 `utf8mb4` + 排序规则 `utf8mb4_general_ci` | `SysInitService.REQUIRED_DB_CHARSET/COLLATION`，向导会校验，不符直接拒绝 |
| 端口 | `8222`（Web/API）、`8008`（rsocket，控制台与 Sidecar 通信） | `alone.properties` / `console.properties` |
| 时区 | `Asia/Shanghai`，MySQL `default-time-zone=+08:00` | 官方镜像的 `shared/*/init.sh` 就是这么设的 |
| 磁盘 | 安装包解压后约数 GB（含 `built-in-drivers` 与 `tools/gh-ost`） | tar 包实测 ~500MB 压缩态 |
| 出网 | 安装上报与版本检查会请求 `https://${clouddm.report.server}` 与 `https://${clouddm.upgrade.server}` | `InstallationReportStarter`、`VersionPromptServiceImpl` |

内网不出网时，上述两个外联请求会失败，但代码里都 `catch` 后只打 `warn` 日志，**不影响启动和业务**。
若要彻底静默，见 §7.2。

---

## 四、元数据库准备

### 4.1 建库建号

```sql
CREATE DATABASE cdmgr DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

CREATE USER 'cdmuser'@'%' IDENTIFIED BY '<强口令>';
GRANT ALL PRIVILEGES ON cdmgr.* TO 'cdmuser'@'%';
FLUSH PRIVILEGES;
```

注意事项：

- **排序规则必须显式写成 `utf8mb4_general_ci`**。MySQL 8 默认是 `utf8mb4_0900_ai_ci`，向导的字符集校验只认
  `utf8mb4_general_ci` 这一种，不匹配会拦住初始化。
- 账号需要 `CREATE / ALTER / INDEX / DROP` 权限（Flyway 建表、改表），只给 `SELECT,INSERT,UPDATE,DELETE` 跑不通。
- 若走「数据迁移」路径（§6.2），还要 `TRIGGER` 与 `REFERENCES` 更稳妥。
- 建议把 `max_allowed_packet` 调到 ≥64MB：应用侧单次上传上限是 64MB
  （`spring.servlet.multipart.max-file-size=64MB`），大 SQL 附件落库会走这个通道。

### 4.2 表结构从哪来

**不要手工执行任何建表 SQL。** 首次启动时，`DmAloneLauncher` 会调用 `InitDBStatusDetector` 判定状态：

| 判定 | 条件 | 行为 |
|---|---|---|
| `Initial` | 没配 JDBC、库连不上、库为空、或没有 `dm_update_history` 表 | 进入**初始化向导**（`InitApplication`），`/api/entry/init/*` 接口免认证 |
| `Upgrade` | 有 `dm_update_history`，但还有未执行的脚本 | 进入**升级向导**，只跑增量迁移 |
| `Ready` | 迁移链完整 | 正常启动完整应用 |

初始化向导一次做完这些事：

1. 校验库存在性、字符集；按需 `CREATE DATABASE`
2. 跑全部 Flyway 脚本，建全部表
3. 灌内置数据：管理员账号与 `Manager` 角色、默认环境（`dm_sys_env` 的 `Default`）、许可证版本字段、
   安全规则（`DmFixSecRules` 从 `sec-rules.xml` 解析入库）、默认集群与 Worker、角色权限标签修复
4. 把向导里填的连接串、JWT、端口等回写到 `conf/alone.properties`
5. 自动重启进程，进入完整应用

所以「表结构同步」这项工作，线上实际动作只有三步：**建库 → 授权 → 打开浏览器走完向导**。

### 4.3 内置数据清单（向导自动写入，不要手工造）

- `dm_auth_user`：主账号 `admin`（`9999999999999999`），邮箱与口令取向导输入
- `dm_auth_role`：`Manager`（`role_id=1`）
- `dm_sys_env`：`Default` / `Default Environment`
- `rdp_auth_version_field`：许可证字段（14 条版本记录）
- `dm_sec_rules` / `dm_sec_spec` / `dm_sec_referer`：安全规则定义（来自 `dm/rules/sec-rules.xml`）
- `dm_sys_cluster` / `dm_sys_worker`：默认集群与默认 Worker
- `dm_sys_conf`、`dm_sys_user_conf`：系统与用户偏好（此后由 UI 维护）

---

## 五、单机模式部署（推荐起步）

单机版把控制台、Sidecar、内置驱动放到一个进程，适合内部单团队使用。**先用这一种，规模上来再换集群。**

### 5.1 安装包方式

```bash
# 1) 上传并解压到固定目录（app.home 就是这个目录）
mkdir -p /opt/cgdm && cd /opt/cgdm
tar -xzf clouddm-alone-4.2.2.tar.gz
# 得到 /opt/cgdm/cgdm/alone

# 2) 确认 JDK
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
$JAVA_HOME/bin/java -version

# 3) 按 §7 修改 conf/alone.properties 中的端口与安全项
vi cgdm/alone/conf/alone.properties

# 4) 启动
cgdm/alone/bin/startup.sh
tail -f cgdm/alone/logs/console.log
```

浏览器打开 `http://<服务器IP>:8222`，进入初始化向导，填写：

| 字段 | 说明 |
|---|---|
| JDBC URL | `jdbc:mysql://<线上MySQL>:3306/cdmgr` |
| 数据库用户名 / 口令 | §4.1 建的账号 |
| JWT secret | **必须换掉**，出厂值在仓库里公开 |
| 管理员账号 / 邮箱 / 口令 | 首个主账号，口令至少满足复杂度要求 |
| server.port | 对外端口，默认 `8222` |
| rsocket dns / port | 单机保持 `127.0.0.1` / `8008` |

向导提交后会执行迁移并自动重启，日志里能看到 `InstallUpgradeLogBus` 输出的迁移进度与
`Initialization completed successfully.`。

停止服务用 `bin/shutdown.sh`。

### 5.2 Docker Compose 方式

单机版另有官方镜像与 compose 模板，适合用容器统一管理进程与日志。**镜像里对配置的注入是固定白名单，不是通用的环境变量映射**，
下面先说清边界，再给可落地的文件。

#### 5.2.1 环境变量只管两件事

约定：**只有元数据库连接与跨域放环境变量，其余全部在 UI 里配。** 对应到实现，可用变量一共 12 个：

| 变量 | 落到配置项 | 说明 |
|---|---|---|
| `APP_WEB_PORT` | `server.port` | Web 端口 |
| `APP_WEB_JWT` | `jwt.secret` | **必改**，出厂值等于公开 |
| `APP_SERVE_NAME` | `clouddm.rsocket.dns` | 单机保持 `127.0.0.1` 或容器名 |
| `APP_SERVE_PORT` | `clouddm.rsocket.console.port` | Sidecar 通信端口 |
| `DB_HOST` / `DB_PORT` / `DB_DATABASE` / `DB_USERNAME` / `DB_PASSWORD` | `spring.datasource.*` | 元数据库连接 |
| `CONSOLE_CROSS_ORIGINS` | `console.config.cross.origins` | 允许跨域访问 API 的浏览器来源，默认 `*`；生产填实际域名 |
| `REPORT_ENABLED` | `clouddm.report.enabled` | 是否上报安装信息，默认 `true`；内网部署建议设为 `false` |
| `UPGRADE_ENABLED` | `clouddm.upgrade.enabled` | 是否检查新版本，默认 `true`；内网部署建议设为 `false` |

生成逻辑在 `package/docker/shared/{alone,console}/init.sh`：首次启动时用 `sed` 把
`copy_*.properties` 模板里的 `%XXX%` 占位符替换成上面这些变量，写入 `conf/alone.properties`（或 `console.properties`）。
**模板里没有占位符的键，写了环境变量也不生效。**

`console` 镜像同样支持这 12 个，集群模式下两个服务一致。

> 上面的变量只在**首次生成配置**时写入 properties。配置文件已存在时想让开关或域名立即生效，改用 Spring 宽松绑定形式，
> 它由 JVM 直接读取、优先级高于配置文件，**不用删卷、不用重建镜像**，重启容器即可：
> `CLOUDDM_REPORT_ENABLED`、`CLOUDDM_UPGRADE_ENABLED`、`CLOUDDM_REPORT_SERVER`、`CLOUDDM_UPGRADE_SERVER`，
> 以及对外地址 `CLOUGENCE_RDP_DEPLOY_CONTEXT_PATH`（如 `https://dbms.redbearai-inc.com/`，版本检查与安装上报地址会随它推导）。

#### 5.2.2 其余配置一律走 UI

以下配置存在元数据库 `dm_sys_conf` 表，由 `RootUserConfig` 的 `@UserConfigDef` 定义，**与容器环境变量完全无关**，
容器起来后登录「系统配置」页面填写：

| 类别 | 项数 |
|---|---|
| LDAP | 28 |
| OIDC | 7 |
| 钉钉 | 6 |
| 飞书 | 9 |
| 邮件 | 11 |
| 企业微信 | 12 |
| 短信 | 6 |

**OIDC 头像**：登录时会把 IdP 返回的头像同步到本平台用户头像（`dm_auth_user.avatar`），优先读 id_token 里的标准 `picture` claim，
为空时回退读 Casdoor 自定义字段 `oauth_DingTalk_avatarUrl`（钉钉头像 URL）。
要让头像生效需满足：① IdP 侧在 id_token 中输出 `picture`（Casdoor 需在应用的 Token 字段/Claim 映射里包含 avatar，
钉钉头像由 Casdoor 从钉钉同步而来）；② 头像 URL 必须是 `http://` 或 `https://`，且**用户浏览器能直接访问**（内网环境要注意
钉钉头像 CDN 是否可达）；③ 加载失败时前端自动回退默认头像，不影响登录。头像在每次 OIDC 登录时刷新。

另外平台**没有 Redis / Kafka 等外部中间件依赖**，缓存走进程内 `LocalCacheComponent`。所以容器化语境下需要注入的
「中间件配置」实际只有 MySQL 元数据库这一项。

#### 5.2.3 构建方式二选一

**方式 A：宿主机出包 + `package.sh --docker`（默认）**

```bash
cd open-cdm/package

# 1) 编译 + 打 tgz（产物：build/cgdm-{alone,console,sidecar}.tar.gz）
./package.sh --build

# 2) 打镜像（load 进本地 docker，并导出 tar 与渲染后的 compose）
./package.sh --docker x86_64
```

产物：

- 镜像 `clougence/cgdm-alone:x86_64-4.2.2`
- `build/docker-alone-x86_64-4.2.2.tar`、`build/docker-console-...tar`、`build/docker-sidecar-...tar`
- `build/docker-alone-x86_64-4.2.2.yml`、`build/docker-cluster-x86_64-4.2.2.yml`（由 `docker-*.yml` 渲染而来）

离线服务器上传 `docker-alone-x86_64-4.2.2.tar` 后 `docker load -i` 导入。**注意构造函数每次都会重新生成
`build/` 下的 yml**，要长期维护的 compose 请另存到部署目录，或修改 `package/docker/docker-alone.yml` 源模板。

这条路的隐含要求：构建机要有 JDK 17+、Node 22、以及能访问 Maven Central 与 npm 源。镜像自身的 apt
源已在 Dockerfile 里换成腾讯云镜像（`MIRROR_HOST`，默认 `mirrors.tencentyun.com`，VPC 外构建用
`./package.sh --docker x86_64 --mirror-host mirrors.cloud.tencent.com`）。CI 或干净服务器上经常不满足
JDK/Node 的要求，所以有方式 B。

**方式 B：多阶段构建，容器内完成出包**

`package/docker/Dockerfile` 是专门为此写的多阶段文件——第一阶段在容器里跑完整构建，后面几个阶段只从第一阶段
取 `tar` 解出来的目录分发，不含 JDK、Gradle 缓存、Node 与前端源码。

```bash
cd /home/myan/open-cdm   # 构建上下文必须是仓库根目录

# MIRROR_HOST 默认 mirrors.tencentyun.com（腾讯云 VPC 内网域名）。
# 构建机不在 VPC 内时改成 mirrors.cloud.tencent.com。
MIRROR=mirrors.tencentyun.com

# 只做单机版时加 PKG_TARGETS=alone：只打 cgdm-alone.tar.gz，
# 跳过 console/sidecar 的出包与运行镜像专用模块的编译（构建时间明显缩短）。
docker build -f package/docker/Dockerfile --target runtime-alone \
  --build-arg PKG_TARGETS=alone \
  --build-arg MIRROR_HOST=$MIRROR -t cgdm-alone:4.2.2 .

docker build -f package/docker/Dockerfile --target runtime-console \
  --build-arg PKG_TARGETS=console \
  --build-arg MIRROR_HOST=$MIRROR -t cgdm-console:4.2.2 .

docker build -f package/docker/Dockerfile --target runtime-sidecar \
  --build-arg PKG_TARGETS=sidecar \
  --build-arg MIRROR_HOST=$MIRROR -t cgdm-sidecar:4.2.2 .
```

`PKG_TARGETS` 默认 `all`（一次出三个包）；单个服务构建时收窄范围即可，Gradle 只会 include 对应的 `pkg-*` 项目
（`alone` / `console` / `sidecar` 都会自动带上 `pkg-builtin-drivers`），console/sidecar 的 boot 模块不再参与编译。
`alone` 仍需要前端 `npmBuild` 与全部 `ds-*` / `plus-*` / `inner-*` 插件 fat jar，这两部分无法按服务裁剪。

四个阶段：

| 阶段 | 作用 | 内容 |
|---|---|---|
| `builder` | 容器内出包 | JDK 17 + Node 22，执行与 `package.sh --build` 相同的 Gradle 命令；`PKG_TARGETS` 控制产出哪些 `cgdm-*.tar.gz`（默认三个） |
| `runtime-alone` | 单机版运行 | JRE 17 + 内置 MySQL 客户端/服务端 + 安装包目录 |
| `runtime-console` | 集群控制台 | JRE 17 + 安装包目录 |
| `runtime-sidecar` | 集群执行节点 | JRE 17 + 安装包目录 |

三个 runtime 阶段**共用同一个 builder**，`docker build` 打三个 target 时只要构建缓存命中，编译只跑一次。
想一条命令出三个镜像用 bake：

```bash
docker buildx bake -f package/docker/docker-bake.hcl

# 外部构建机（不在腾讯云 VPC 内）：
docker buildx bake -f package/docker/docker-bake.hcl --set '*.args.MIRROR_HOST=mirrors.cloud.tencent.com'

# 只出单机版且只打 alone 包：
docker buildx bake -f package/docker/docker-bake.hcl alone \
  --set 'alone.args.PKG_TARGETS=alone'
```

关键实现点：

1. **构建上下文是仓库根目录**，不是 `package/docker/`。`.dockerignore` 已把 `.git`（135MB）、
   `frontend/node_modules`（1.4GB）挡在上下文外。
2. **构建命令与 `package.sh` 一致**：`-Pprofile=output` 非空是 `tgz` 任务的生效条件，`-PbuildFrontend` 触发前端
   `npm run build:release`。`-Ptarget` 默认 `all`；传入单个服务（`alone` / `console` / `sidecar`）时只 include 对应
   `pkg-*` 项目，并把 Gradle 任务收窄为 `:pkg-<svc>:tgz`，跳过其他服务的出包。
3. **基础镜像只有 JRE 版本**。仓库里 `eclipse-temurin:17-jdk-noble` 并未同步，构建阶段在 `17-jre-noble`
   上 `apt install openjdk-17-jdk-headless`，并软链成 `/opt/jdk17` 供 `JAVA_HOME` 使用（避免写死
   `java-17-openjdk-amd64` 这种带架构的路径）。若内网推了 JDK 镜像，用
   `--build-arg BUILDER_IMAGE=<registry>/eclipse-temurin:17-jdk-noble` 覆盖可省掉这一步。
4. **三个 cache mount**（Gradle 依赖、npm 下载缓存、内置驱动 bundle）让重复构建不重新下载。
   内置驱动 bundle 约 155MB、前端依赖约 1.4GB，这条对迭代速度影响最大。
   不缓存 `frontend/node_modules`：有 `package-lock.json` 时 `npmInstall` 走 `npm ci`，会先清空该目录，缓存无收益。
   如果构建机**无法出网**、必须复用已有 bundle，去掉 `.dockerignore` 里对
   `package/pkg/builtin-drivers/bundle` 的忽略，并删掉 Dockerfile 中对应的 `--mount` 行。

   bundle 的缓存挂载点是 `package/pkg/builtin-drivers/.cache`（父目录），而不是 bundle 目录本身：
   `generateBuiltinDrivers` 的 `doFirst` 会 `delete outputDir` 后重建，而挂载点本身删不掉
   （`rm -rf` 报 `Device or resource busy`），挂在父目录上才能正常删除重建。bundle 的实际位置由
   `CG_BUILTIN_DRIVERS_BUNDLE_DIR` 指向 `.cache/bundle`，这个环境变量是 `build.gradle` 原本就支持的。
5. **产物完整性校验**：builder 阶段结束前检查所选服务的 `cgdm-*.tar.gz` 都存在（默认三个），缺一个就让构建失败，
   而不是把残缺产物带进运行阶段。
6. 构建期内存：`gradle.properties` 默认 `-Xmx8192m`。构建机内存不足时加
   `--build-arg GRADLE_JVMARGS=-Xmx4096m`，同时建议 `--parallel --max-workers` 下调。
7. **所有下载源已改为腾讯云镜像**，由单个 `--build-arg MIRROR_HOST` 控制（默认
   `mirrors.tencentyun.com`，VPC 内网域名）：

   | 下载内容 | 地址 |
   |---|---|
   | apt（Ubuntu 软件包） | `https://$MIRROR_HOST/ubuntu`（arm64 自动切 `ubuntu-ports`） |
   | Node.js 运行时 | `https://$MIRROR_HOST/nodejs-release` |
   | npm 依赖 | `https://$MIRROR_HOST/npm/` |
   | Maven 依赖 / Gradle 插件 | `https://$MIRROR_HOST/nexus/repository/{maven-public,gradle-plugins}` |
   | Gradle 发行版 | `https://$MIRROR_HOST/gradle` |
   | 内置 JDBC 驱动 | 同 Maven 依赖 |

   其中三处需要特别说明：

   - **apt**：基础镜像的源是 `archive.ubuntu.com` / `security.ubuntu.com`（deb822 格式的
     `/etc/apt/sources.list.d/ubuntu.sources`），在腾讯云内网不可达，Dockerfile 在每个阶段
     `apt-get update` 之前用 sed 替换域名。
   - **npm**：`frontend/.npmrc` 写的是 `registry.npmmirror.com`，且 `package-lock.json` 里 1849 处
     `resolved` 都写死了该域名。除设 `NPM_CONFIG_REGISTRY` 外，还必须设
     `NPM_CONFIG_REPLACE_REGISTRY_HOST=always`——npm 默认的 `npmjs` 模式只重写
     `registry.npmjs.org`，不会改写锁文件里已经写死的 npmmirror 地址。
   - **Gradle**：仓库里的 `buildSrc` 用的是 `mavenCentral()` / `gradlePluginPortal()`，没有改源码，
     而是通过 `package/docker/gradle/tencent-mirrors.gradle` 这个 init script 在构建期重定向。
     init script 对主构建和 `buildSrc` 两个 Gradle 构建都生效；本地开发仍走 Maven Central。
     内置驱动的下载源（默认 `repo1.maven.org`）由同一个 init script 通过 `JavaExec.systemProperty`
     注入，因为它跑在 fork 出的子进程里，不继承 Gradle daemon 的 `-D`。

   `mirrors.tencentyun.com` 只在腾讯云 VPC 内可解析。构建机不在 VPC 内时，把 `MIRROR_HOST` 换成
   `mirrors.cloud.tencent.com`（公网域名，内容相同）。

本文件不涉及 `build-docker.sh` 的镜像命名与多架构导出；需要 `x86_64` / `arm64` 双平台 tar 时
仍走方式 A。方式 B 默认产出宿主架构镜像，跨架构构建加 `--platform=linux/amd64` 即可。

#### 5.2.4 部署文件

`docker-compose.yml`（外置 MySQL）：

```yaml
services:
  dm_alone:
    image: ${CGDM_IMAGE}
    container_name: cgdm-alone
    restart: always
    ports:
      - "${APP_WEB_PORT}:8222"
      - "${APP_SERVE_PORT}:8008"
    volumes:
      - cgdm_alone_conf:/root/cgdm/alone/conf
      - cgdm_alone_logs:/root/cgdm/alone/logs
      - cgdm_alone_data:/root/cgdm/alone/data
    environment:
      APP_WEB_PORT: ${APP_WEB_PORT}
      APP_WEB_JWT: ${APP_WEB_JWT}
      APP_SERVE_NAME: ${APP_SERVE_NAME}
      APP_SERVE_PORT: ${APP_SERVE_PORT}
      MYSQL_EMBEDDED: "false"
      DB_HOST: ${DB_HOST}
      DB_PORT: ${DB_PORT}
      DB_DATABASE: ${DB_DATABASE}
      DB_USERNAME: ${DB_USERNAME}
      DB_PASSWORD: ${DB_PASSWORD}
      CONSOLE_CROSS_ORIGINS: ${CONSOLE_CROSS_ORIGINS}
    extra_hosts:
      # 仅当元数据库跑在宿主机上时需要
      - "host.docker.internal:host-gateway"

volumes:
  cgdm_alone_conf:
  cgdm_alone_logs:
  cgdm_alone_data:
  # 不挂 cgdm_mysql_data：外置库不需要
```

`.env`：

```dotenv
CGDM_IMAGE=clougence/cgdm-alone:x86_64-4.2.2

APP_WEB_PORT=8222
APP_SERVE_PORT=8008
APP_SERVE_NAME=dm_alone
# 必改：openssl rand -base64 64
APP_WEB_JWT=<64 位以上随机串>

DB_HOST=10.0.0.21
DB_PORT=3306
DB_DATABASE=cdmgr
DB_USERNAME=cdmuser
DB_PASSWORD=<线上强口令>

# 生产填实际站点地址；同源部署可留空
CONSOLE_CROSS_ORIGINS=https://dm.internal.example.com
```

启动：

```bash
docker compose --env-file .env up -d
docker compose logs -f dm_alone
```

如果沿用镜像自带的 `build/docker-alone-*.yml`，默认会起内置 MySQL（`MYSQL_EMBEDDED: "true"` + `cgdm_mysql_data` 卷），
外置库场景要显式改成 `"false"` 并去掉该卷，否则容器内的 mysqld 仍会初始化并占用 `/var/lib/mysql`。

口令不建议直接写进 compose 或 `.env`。要更稳可用 compose `secrets` 或只读挂载文件，但那需要改 `init.sh` 读取文件，
属于模板改造范围。

#### 5.2.5 致命陷阱：配置只在首次启动生成

`shared/{alone,console}/init.sh` 都是这个结构：

```bash
if [ ! -f "$DST_CONF_FILE" ]; then
  # 用环境变量生成 alone.properties / console.properties
fi
```

**配置文件一旦落到 volume（`cgdm_alone_conf`），之后改环境变量不会重新生成。** 表现为：改了 `DB_HOST`、`APP_WEB_JWT`，
重启容器日志一切正常，但连的还是旧库、旧密钥。三种处理方式：

| 做法 | 命令 | 影响范围 |
|---|---|---|
| 只删配置卷（**推荐**） | `docker compose down` → `docker volume rm <proj>_cgdm_alone_conf` → `up -d` | 重新生成配置，数据库数据保留 |
| `docker compose down -v` | — | **连 MySQL 数据一起删**，仅限测试环境 |
| 直接改 volume 里的 properties | `docker compose cp` / 进容器 `vi` | 手工易出错，且下次删卷即丢失 |

外置库场景还要留意：`load_persisted_datasource_conf()`（从持久化配置回收内嵌 MySQL 账号）只在 `MYSQL_EMBEDDED=true`
分支执行，外置库时环境变量是唯一来源，因此切库时务必删配置卷。

向导提交填写的 JDBC / JWT 会经 `SysInitService.replaceConfigLines` **回写** `conf/alone.properties`，所以首次
初始化之后，该文件里是向导的值，环境变量只在下一次重新生成配置时才生效。

**升级旧镜像时的新增配置项**：新版模板新增的占位符（如 `clouddm.report.enabled=%REPORT_ENABLED%`）不会补进已存在的
`conf/*.properties`。旧 conf 卷有两种做法：手工在 properties 末尾补对应行（如 `clouddm.report.enabled=false`），
或直接在 compose 里注入 `CLOUDDM_REPORT_ENABLED=false` / `CLOUDDM_UPGRADE_ENABLED=false`——后者由 Spring 读取，
优先级更高，不用改文件也不用删卷。

#### 5.2.6 集群模式 compose

`package/docker/docker-cluster.yml` 含 `dm_mysql` / `dm_console` / `dm_sidecar` 三个服务。要点：

1. Console 的 `DB_HOST` 指向 `dm_mysql`（同 compose 网络内用服务名）
2. Sidecar 不连元数据库，只通过 `APP_SERVE_NAME` / `APP_SERVE_PORT` 指向 Console，另需 `DM_CLIENT_AK` / `DM_CLIENT_SK` / `DM_CLIENT_WSN`
3. **AK/SK/WSN 必须来自 Console 初始化后的生成结果**（§6.1），不能沿用模板里的示例值
4. `CONSOLE_CROSS_ORIGINS` 只在 Console 上生效

#### 5.2.7 启动后校验

```bash
# 配置确实按环境变量生成，不是残留旧文件
docker exec cgdm-alone grep -E 'jdbcurl|cross.origins' /root/cgdm/alone/conf/alone.properties

# 目录挂载与卷都在
docker compose ps
docker volume ls | grep cgdm_alone

# 走初始化向导
# http://<IP>:8222/#/initialization
```

浏览器控制台不应出现 CORS 报错；若出现，检查 `CONSOLE_CROSS_ORIGINS` 是否与页面实际访问的协议 + 域名 + 端口完全一致
（含 `https://`，且不带末尾斜杠）。改完记得按 §5.2.5 删配置卷重建。

**健康检查接口：** `GET /healthcheck`（根路径，无需登录）。

- 元数据库可达时返回 `200`，正文 `ok`。
- 元数据库不可达时返回 `503`，正文 `database unavailable`；原因只写日志，不对外暴露连接串或账号。
- 系统处于初始化 / 升级模式时该路径**返回 `404`**：升级向导跑在 `InitApplication` 里，不含
  `DmHomeController`；请求落到静态资源处理器后由 `GlobalExceptionHandler` 统一按 `404` 返回，
  仅记 `DEBUG` 日志、不写 `ERROR` 堆栈也不上报 Sentry，避免探针刷屏。此时服务本身是正常的，
  只是在等人工操作，**不能判为故障**。
- 示例 compose 与 k8s 清单已内置对应该接口的探针。

#### 5.2.8 容器健康检查与自动重启

`healthcheck` 只负责把容器标成 `healthy` / `unhealthy`，**Docker 和 Compose 都不会因为 unhealthy 重启容器**；
`restart: always` 只处理进程退出。要做到「不健康就重启」，必须额外有一个执行者。示例 compose 用
`willfarrell/autoheal` 作为该执行者：它监听 Docker 的健康状态事件，对带 `autoheal: "true"` 标签的容器执行重启。

```yaml
services:
  dm_alone:
    # ...
    labels:
      autoheal: "true"
    healthcheck:
      test: ["CMD-SHELL", "c=$$(curl -s -o /dev/null -m 4 -w '%{http_code}' http://127.0.0.1:8222/healthcheck); [ \"$$c\" = 200 ] || [ \"$$c\" = 404 ]"]
      interval: 30s
      timeout: 5s
      retries: 3
      start_period: 180s

  autoheal:
    image: willfarrell/autoheal:1.2.0
    restart: always
    environment:
      AUTOHEAL_CONTAINER_LABEL: autoheal
      AUTOHEAL_INTERVAL: "30"
      AUTOHEAL_START_PERIOD: "300"
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock
```

判定口径按部署形态区分，示例文件已按此配置：

| 形态 | `503`（元数据库不可达） | 理由 |
|---|---|---|
| 单机版（`MYSQL_EMBEDDED=true`） | 记不健康，参与重启 | MySQL 在同一容器内，重启能一并拉起 mysqld |
| 集群版 Console | 记健康，不重启 | 元数据库是独立容器，重启 Console 修不好 DB，只会形成重启循环 |
| 任意形态 `404` | 记健康，不重启 | 处于初始化 / 升级向导模式，重启会打断向导 |
| 连接被拒 / 超时 | 记不健康，参与重启 | 进程卡死或已退出，这是真正需要重启的场景 |

注意事项：

- **只改 compose 文件即可生效**，`healthcheck` 定义在 compose 中会覆盖镜像内定义，不需要重建后端镜像。
  记住 `docker compose` 里 `$` 要写成 `$$`，否则会被当成 compose 变量替换。
- `autoheal` 需要挂载 `/var/run/docker.sock`，等同于给了容器 root 级 Docker 控制权，介意的话改用下文的
  Swarm 方案或外部脚本。
- 镜像需能从部署环境拉取；内网请把 `willfarrell/autoheal:1.2.0` 换成内部仓库中的同一镜像（或先 `docker save` / `load`）。
- `AUTOHEAL_START_PERIOD` 是容器启动后的观察期，`start_period` 与之叠加，避免启动慢时被反复重启。
- 验证：`docker inspect --format '{{.State.Health.Status}}' cgdm-alone` 看状态，
  `docker events --filter event=health_status` 看事件流，`docker logs cgdm-autoheal` 看重启记录。

替代方案：**Docker Swarm 模式**（`docker stack deploy -c docker-cluster.yml cgdm`）原生支持探针失败后重调度任务，
不需要额外镜像；代价是部署模型从 compose 切到 service，`container_name` 等字段不再生效。

k8s 清单里的 `livenessProbe` 由 kubelet 直接执行重启，无需 autoheal，但要注意同样的初始化窗口问题——
首次部署完成向导前不要把 `/healthcheck` 挂成 liveness，或把 `initialDelaySeconds` 调到足够大。

---

## 六、集群模式部署（需要时）

集群版拆成 Console 与 Sidecar：Console 跑 Web 与调度，Sidecar 跑真正连数据库的执行作业，适合多机房/多网络域。

### 6.1 部署顺序

**顺序不能颠倒**，Sidecar 的凭据来自 Console 初始化后的生成结果：

1. 解压并启动 Console（`cgdm-console`），完成 §5 的初始化向导（它自己跑完全部迁移）
2. 在 Console 里添加 Sidecar 机器，拿到 `AK / SK / WSN`
3. 把三项写进 Sidecar 的 `conf/global_conf.properties`：

   ```properties
   clouddm.auth.ak=<实际 AK>
   clouddm.auth.sk=<实际 SK>
   clouddm.worker.wsn=<实际 WSN>
   clouddm.console.host=<Console 内网地址>
   clouddm.console.port=8008
   ```

4. 启动 Sidecar：`cgdm/sidecar/bin/startup.sh`
5. 回 Console 确认该 Worker 状态为在线

Console 侧要同步改 `clouddm.rsocket.dns` 为 Sidecar 可达的地址；多 Sidecar 时该值要指向能解析到多个节点的地址。

### 6.2 两种模式的取舍

| | 单机 | 集群 |
|---|---|---|
| 数据库连接发起方 | 同进程 | Sidecar 节点 |
| 适合 | 单团队、库都在同一网络域 | 跨网段、按机房就近、高并发执行 |
| 运维成本 | 一个进程 | Console + N 个 Sidecar + rsocket 端口互通 |
| 升级 | 停一个进程 | 先升 Sidecar 再升 Console |

治理链路（预检、自动执行、发布单）在两种模式下逻辑一致，**选型只影响部署与网络，不影响功能**。

---

## 七、配置修改清单

### 7.1 `conf/alone.properties`（或 `conf/console.properties`）

> **两种部署方式修改位置不同**：安装包方式直接改 `conf/*.properties`；Docker Compose 方式**不要改容器里的文件**
> （删卷即丢，且首次启动后不会重新生成），只通过 §5.2.1 的 12 个环境变量修改元数据库连接与 `CONSOLE_CROSS_ORIGINS`。
> 下表「建议调整」里的键在镜像模板中**没有占位符**，Compose 方式想改只能改 `package/docker/shared/*/*.properties` +
> `init.sh` 的 sed 链，或起步后进 UI 配置对应项。

**必改：**

| 配置项 | 出厂值 | 上线值 |
|---|---|---|
| `server.port` | `8222` | 按网关规划，注意与现有服务避让 |
| `jwt.secret` | `jwt67843ad4s118123ycgve45uk12ghd3vli4u510fd9z35hec2hegre876n1g3sa8s2o` | **随机字符串，≥64 字符**，仓库里的值等于公开，不改等于会话可伪造 |
| `spring.datasource.jdbcurl` | `jdbc:mysql://127.0.0.1:3306/cdmgr` | 线上 MySQL 地址 |
| `spring.datasource.username` | 空 | `cdmuser` |
| `spring.datasource.password` | 空 | 强口令 |
| `console.config.cross.origins` | `*` | 改为实际访问域名，或直接用同源部署并留空；Docker 方式对应 `CONSOLE_CROSS_ORIGINS` |
| `clougence.rdp.deploy.context-path` | `https://dbms.redbearai-inc.com/` | 对外访问地址（含协议、末尾 `/`）。审批通知、公开链接等由它拼接，**域名或端口变化时必须同步** |

**建议调整：**

| 配置项 | 出厂值 | 建议 |
|---|---|---|
| `clougence.rdp.console.oppassword` | `false` | 生产改 `true`，高风险操作要求二次校验 |
| `clouddm.console.max-tx-session-user` | `20` | 按并发用户数上调 |
| `dw.sidecar.online.max-queue` | `400` | 按并发查询量上调（官方镜像示例给到 `4000`） |
| `dw.sidecar.export.max-queue` | `400` | 同上 |
| `dw.sidecar.online.max-executor` | `200` | 与机器核数匹配 |
| `dm.sidecar.sqlAudit.enable` | `true` | 需要 SQL 审计留痕就保持 `true` |
| `editor.query.test` | `false` | 保持 `false`，避免编辑器内直连测试 |

| `clouddm.release.public.snapshot-dir` | `data/public-release` | 公网只读快照的落盘目录（相对应用工作目录）。nginx 静态站点需指向该目录；Docker 方式已挂载 `./data/public-release`，见 §7.5 |

**外联相关：** 对外地址只需配置一处 `clougence.rdp.deploy.context-path`（见上表），Docker 部署也可以不改文件，
直接用环境变量 `CLOUGENCE_RDP_DEPLOY_CONTEXT_PATH` 注入（启动时生效、优先级更高）。`clouddm.upgrade.server`
（版本检查）与 `clouddm.report.server`（安装上报）未显式配置时自动取该地址的主机部分，无需重复填写；
如需指向独立的更新服务，再单独设置这两个键覆盖。两个开关默认 `true`。

- **安装上报**：`clouddm.report.enabled=false` 关闭。启动日志只有一行 `Skip installation report`，不再发起外联。
- **版本检查**：`clouddm.upgrade.enabled=false` 关闭。关闭后不再请求版本列表和更新说明，也不会有升级提示。
- Docker 方式直接注入 `CLOUDDM_REPORT_ENABLED=false`、`CLOUDDM_UPGRADE_ENABLED=false` 即可（示例 compose / k8s 已默认写成 `false`）。
  这两个变量由 Spring 直接读取，**对已存在的 conf 卷也生效**。
- 不要用清空域名来关闭功能：代码是 `"https://" + server` 拼接，空值会产生非法 URL（异常被 `catch`，但日志噪音更大）。

### 7.2 JVM 参数：`bin/setenv.sh`

出厂 `-Xms1024m -Xmx2048m`。治理链路会持有 SQL 快照、diff 结果、导出流，数据量大时建议上调：

```bash
JAVA_OPTS="${JAVA_OPTS} -Xms4096m -Xmx4096m"
```

同文件已设置 `-Dapp.logPath=${LOG_PATH}`、`-XX:HeapDumpPath=${LOG_PATH}/java.hprof`、
`-Djava.security.properties=${APP_HOME}/conf/java-security.properties`，**不要删除后者**，否则 JVM 安全策略回落到默认。

日志按 `conf/logback.xml` 与 `default_alone.properties` 的 `logging.file.max-size=200MB`、
`max-history=30` 滚动，注意给 `logs/` 留足空间（含 hprof 转储）。

### 7.3 反向代理（如果前面挂 nginx）

前端是 **Hash 路由**（`createWebHashHistory`），`/#/ticket` 这类路径不需要任何 rewrite 规则，直接 `proxy_pass` 即可。

必须处理的两点：

```nginx
server {
    listen 443 ssl;
    server_name dm.internal.example.com;

    # 大 SQL 附件上传，与 spring.servlet.multipart.max-file-size=64MB 对齐
    client_max_body_size 64m;

    location / {
        proxy_pass http://10.0.0.11:8222;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # WebSocket：SQL 执行、初始化日志、任务进度都走这里，缺 upgrade 头会表现为「一直转圈」
    location /api/entry/ws/ {
        proxy_pass http://10.0.0.11:8222;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_read_timeout 3600s;
    }
}
```

**代理上游地址**：上面的 `proxy_pass` 建议指向宿主机发布端口（如 `http://127.0.0.1:8222`），不要写死容器 IP。

> **登录 / 注销路径不能只交给 SPA。** 除 `/api/` 外，`/login`、`/logout`、`/callback/` 必须转发到后端。
> 如果根路径写成 `try_files $uri $uri/ /index.html`，访问 `/logout` 会返回前端页面而不是后端 302：
> 浏览器只重新加载了 SPA，JWT Cookie 没被清除，页面上看就是「点了注销又回到系统里」。
> 排查方式：浏览器 Network 中 `/logout` 的响应应为 302（Location 指向 IdP 或 `/#/login`），
> `console.log` 中也应出现 `path=/logout` 的请求日志；两者都没有说明请求被静态站吞掉了。
>
> ```nginx
> location = /logout { proxy_pass http://127.0.0.1:8222; proxy_set_header Host $host; }
> location ^~ /callback/ { proxy_pass http://127.0.0.1:8222; proxy_set_header Host $host; }
> ```
>
> 平台自身退出后固定回到 `#/login`（统一认证直跳页）。`#/login` 按 OIDC 可用性自动跳转 IdP，
> OIDC 不可用时显示错误态和「使用账号密码登录」回退链接。`#/dologin`（登录方式选择页）不作为
> 对外入口，只由登录页回退链接进入。
> OIDC 的 SSO 会话在 IdP 侧：若 IdP 的 `end_session_endpoint` 未生效，`#/login` 自动跳转时仍可能
> 免密进入，这是 SSO 的预期行为，不属于平台注销失败。
>
> **注销后仍处于登录态（2026-12-05 修复）**：除上面的代理问题外，还有一个 Cookie 作用域问题。
> 登录时 `dm_jwt_token` 写入 `Domain=<部署域名>`（取 `clougence.rdp.deploy.context-path`）；
> 旧版本每个已登录请求的刷新逻辑会把同一个 token 再写一次为 host-only cookie（不带 Domain）。
> 按 RFC 6265bis，host-only 与带 Domain 的同名 cookie 是两条独立记录，注销只删掉带 Domain 的那条，
> host-only 副本继续有效，因此 `/logout` 已返回 302、`queryLoginUser` 仍返回 200 和用户信息。
>
> 现象确认：DevTools → Application → Cookies 中出现两条同名 `dm_jwt_token`（一条带 Domain、一条不带）。
> 修复后刷新与注销使用与登录一致的 Domain/Path，注销时同时清理两种作用域；升级后用户再点一次注销即可清除历史遗留的 host-only 副本。
容器 `--force-recreate` 后 IP 会变，nginx 启动时缓存的旧 IP 会表现为访问返回 **502 Bad Gateway**
（`upstream_response_time` 接近 0、上游地址是已释放的容器 IP）。若必须直连容器 IP，需在 compose 里固定
`ipv4_address`，或每次重建后 reload nginx。更稳的做法是把端口只发布到回环：`ports: ["127.0.0.1:8222:8222"]`。

> 已有部署注意：Docker 镜像只在**首次启动**生成 `conf/alone.properties`，已持久化的 conf 不会随升级覆盖。
> 修改域名后要同步改现有 conf 里的 `clougence.rdp.deploy.context-path`、`clouddm.upgrade.server`、
> `clouddm.report.server`，否则外部链接仍指向旧域名。

### 7.4 应用内系统偏好（登录后在 UI 里设，存在 `dm_sys_conf`）

| 偏好 | 作用 | 上线建议 |
|---|---|---|
| `hideStandardTicketEntry` | 隐藏旧版普通工单入口，只保留治理 v2 提单 | 治理全量铺开后打开；灰度期保持关闭 |
| 审批引擎 | 内置审批 / 外部（钉钉等） | 按 §8 集成文档配置 |

### 7.5 公网只读快照部署

生产发布单只读页与钉钉选单预览页都是**纯静态 HTML**：平台在创建、绑定、审批流转、执行状态变化等关键节点渲染整页写入磁盘，公网站点只做文件读取，不转发任何后端接口。这样公网侧即使被绕过 nginx 规则，也拿不到 `/api/` 入口和数据库直连能力。

**生成与目录**

- 唯一的 16 位 token 页面：`<快照根目录>/public/release/<token>.html`，URL 为 `https://<公网域名>/public/release/<token>.html`。选中工单后先渲染选单页，建单后同一文件变为发布单页。
- 旧 43 位选单页 `/public/tickets/<token>.html` 已下线：平台启动时清理该目录，升级迁移同时删除 `dm_ticket_selection_link` 表。nginx 不要再保留 `/public/tickets/` 规则。
- 快照根目录由 `clouddm.release.public.snapshot-dir` 控制，默认 `data/public-release`（相对应用工作目录，即安装包的 `app.home`）。目录必须对运行平台的用户可写。
- 页面自包含（内联 CSS，无 JS、无外链、无字体/CDN），所有动态值经模板转义；SELECT 结果的列/行数据不写入页面。
- 发布单每次成功状态变更后都会重写页面；平台启动约 30 秒后还会重刷一次当前所有未过期的发布单页面，部署/重启后无需等待下一次状态变更。
- 写文件采用临时文件 + 原子 rename，读取方不会看到半截页面。渲染在业务事务提交后异步执行，失败只记日志，不影响建单/审批。

**Docker 方式**：`package/docker/docker-alone.yml` 与 `docker-cluster.yml` 已把宿主机 `./data/public-release` 挂到容器内对应目录，nginx 直接读宿主机这个目录即可。Compose 中 `./` 相对于 compose 文件所在目录；请让 nginx 与 compose 使用同一份 `data/public-release`，不要各挂各的卷。

**nginx（公网 server，只读静态）**

```nginx
server {
    listen 443 ssl;
    server_name <公网域名>;

    # 只暴露快照根目录，且不列出目录、不跟随符号链接。
    root /srv/cgdm/data/public-release;
    autoindex off;

    # 只有 16 位 token 一个页面规则。
    # 含 {n} 量词的正则必须加引号，否则 nginx 会把 { 当作配置块起始。
    location ~ "^/public/release/[A-Za-z0-9]{16}[.]html$" {
        try_files $uri =404;
        add_header X-Content-Type-Options "nosniff" always;
        add_header Referrer-Policy "no-referrer" always;
        add_header Content-Security-Policy "default-src 'none'; style-src 'unsafe-inline'; img-src data:" always;
        add_header X-Robots-Tag "noindex, nofollow" always;
        # 关键节点会重写同一文件，不要让浏览器/钉钉内置浏览器长期缓存旧状态。
        add_header Cache-Control "no-store" always;
    }

    # 其余一律 404：这个 server 不提供 SPA、不提供 /api/、不做 proxy_pass。
    location / { return 404; }
}
```

要点：

- **不要**在这个 server 里保留控制台的 `location /api/`、`location /` 前端静态资源或 `proxy_pass`。公网站点的唯一职责是发 `.html` 文件。
- 快照目录只给平台写、nginx 读，不要开放 PUT/上传；nginx 进程用只读挂载即可。
- 不要把 OIDC 回调、登录页放到这个公网域名下；它们仍走内网/办公网的平台域名。
- 老版本 `https://<域名>/#/public/release?token=...` 依赖后端匿名接口，已废弃。升级后请把所有对外链接替换为 `/public/release/<token>.html`；确认不再使用后，公网侧不要保留 `/api/entry/public/` 的代理规则。

**失效与清理**

- 发布单 token 绑定后 3 天过期；选单预览链接同样 3 天。平台每 5 分钟删除过期 token 记录及其 HTML 文件，请勿手工延长文件寿命；过期到文件被删之间最多少量分钟仍可访问，需要立即失效请手动删文件。
- 发布单在有效期内可被“作废重签/重新绑定”等业务分支复用同一 token；页面内容以最近一次关键节点渲染为准，浏览器端拿到的旧副本不代表最新状态。
- 需要立刻撤下某条链接时，删除对应 `<token>.html` 并清理数据库 token 行；仅删文件会在下一次关键节点重写时恢复。

**上线校验**

```bash
# 1) 平台侧已生成文件（容器内路径按部署方式调整）
ls -l /srv/cgdm/data/public-release/public/release/*.html | tail

# 2) 公网只读站返回 200 且是 HTML，不经过后端
curl -sSI "https://<公网域名>/public/release/<token>.html" | head

# 3) 公网站点不应存在任何 API
curl -s -o /dev/null -w '%{http_code}\n' "https://<公网域名>/api/entry/public/release/detail"

# 4) 目录遍历与错误 token 必须 404
curl -s -o /dev/null -w '%{http_code}\n' "https://<公网域名>/public/release/"
curl -s -o /dev/null -w '%{http_code}\n' "https://<公网域名>/public/release/not-a-token.html"
```

---

## 八、数据库迁移路径二选一

### 8.1 路径 A：空库 + 向导（推荐，全新上线）

适用：线上从零开始，配置（数据源、项目、映射、审批模板）本来就要按生产环境重建。

做法就是 §4.1 建库 + §5 走向导。**这是唯一无风险路径**，迁移链由程序按顺序执行，`dm_update_history` 自然完整。

上线后需要人工建的业务数据（库内没有任何种子）：

1. 数据源实例（生产库、预发库）与账号授权
2. 项目 / 项目组（治理工单的归属维度）
3. 服务（`dm_db_service`）与库映射（`dm_db_pair`）——**这是治理链路的开关**，
   未登记的库不产生 `PRE_DDL` / `PROD_DML` 工单，行为与普通工单一致，天然适合灰度
4. 角色与成员、审批模板、外部审批对接

### 8.2 路径 B：整库搬迁 + 清理（把测试环境配置带到线上）

适用：测试环境里已经配好了大量数据源、项目归属、库映射、审批模板，不想重建。

**第一步，整库导出（必须包含 `dm_update_history`）：**

```bash
mysqldump -h<测试库> -u<user> -p \
  --single-transaction --quick --routines --triggers \
  --default-character-set=utf8mb4 \
  cdmgr > cdmgr_full_$(date +%Y%m%d).sql
```

**第二步，确认迁移追踪表在导出文件里**——这是这条路的关键，缺了它线上首次启动会重跑全部脚本：

```bash
grep -c "dm_update_history" cdmgr_full_*.sql     # 必须 > 0
```

**第三步，导入线上空库：**

```bash
mysql -h<线上库> -u<user> -p --default-character-set=utf8mb4 cdmgr < cdmgr_full_*.sql
```

**第四步，清理测试业务数据。** 按域列出，执行前先 `SELECT COUNT(*)` 确认命中行数，并**先备份整库**：

```sql
-- ① 工单与审批
DELETE FROM dm_approval_process_activity;
DELETE FROM dm_approval_process;
DELETE FROM dm_approval_person;
DELETE FROM dm_approval;
DELETE FROM dm_auth_approval;

-- ② 治理工单的语句、快照、版本
DELETE FROM dm_ticket_db_stmt;
DELETE FROM dm_ticket_stmt_revision;
DELETE FROM dm_ticket_stmt_schema;
DELETE FROM dm_ticket_details_inst;

-- ③ 生产发布单
DELETE FROM dm_prod_release_stmt_segment;
DELETE FROM dm_prod_release_stmt_schema;
DELETE FROM dm_prod_release_stmt;
DELETE FROM dm_prod_release;
DELETE FROM dm_release_public_token;
DELETE FROM dm_release_selection_create;

-- ④ 执行任务与执行单元
DELETE FROM dm_exec_auto_task;
DELETE FROM dm_exec_auto_job;
DELETE FROM dm_sql_execution_attempt;
DELETE FROM dm_sql_execution_plan;
DELETE FROM dm_sql_execution_revision;
DELETE FROM dm_sql_execution_verification;

-- ⑤ 变更与事件流
DELETE FROM dm_db_change_event;
DELETE FROM dm_change_trigger_receipt;
DELETE FROM dm_change_flow_item;
DELETE FROM dm_change_flow;
DELETE FROM dm_change_item;
DELETE FROM dm_change_batch;
DELETE FROM dm_change_transfer;
DELETE FROM dm_change_version;
DELETE FROM dm_change;

-- ⑥ 治理审计与巡检
DELETE FROM dm_gov_ownership_audit;
DELETE FROM dm_gov_submission_task;
DELETE FROM dm_gov_schema_patrol_item;
DELETE FROM dm_gov_schema_patrol_run;
DELETE FROM dm_gov_route_override;
DELETE FROM dm_gov_schema_gate_override;

-- ⑦ 会话、缓存、审计日志
DELETE FROM dm_exec_session;
DELETE FROM dm_exec_sql_audit;
DELETE FROM dm_ds_meta_data;
DELETE FROM dm_mon_biz_log;
DELETE FROM dm_mon_op_audit;
DELETE FROM dm_mon_web_view_log;
DELETE FROM dm_mon_alert_event_log;
DELETE FROM dm_auth_csrf_token;
DELETE FROM dm_auth_verify;
```

**第五步，保留但必须改数据的表：**

| 表 | 处理 |
|---|---|
| `dm_auth_user` | 只保留新的主账号；测试子账号全部删除。`account_type='PRIMARY_ACCOUNT'` 只能有一个 |
| `dm_auth_role` / `dm_auth_user_auth` | 保留 `Manager` 角色；按生产重新分配成员 |
| `dm_auth_mfa` / `dm_auth_mfa_challenge` | 清空，让所有人重新绑定 |
| `dm_ds` | **保留但必须逐条改成生产连接串**，否则线上会连到测试库 |
| `dm_db_pair` / `dm_db_service` | 保留结构，按生产库重建映射 |
| `dm_gov_project` / `dm_gov_project_group` / `dm_perm_group*` | 保留，按组织架构重建 |
| `dm_sys_conf` / `dm_sys_user_conf` | 保留，但复核 `hideStandardTicketEntry` 等偏好与测试环境一致 |
| `dm_auth_user` 的 AK/SK | 保留主账号的即可，子账号数据随之删除 |

**绝对不要删的表**（删了要重建环境或功能异常）：

- `dm_update_history`：迁移追踪，删了下次启动会重跑全部脚本
- `dm_sec_rules` / `dm_sec_spec` / `dm_sec_referer`：安全规则定义，来自内置 XML
- `rdp_auth_version_field`：许可证字段
- `dm_sys_env`：默认环境
- `dm_sys_cluster` / `dm_sys_worker`：集群与默认 Worker，删了 Console 找不到执行节点
- `dm_approval_template` / `ds_appro_template`：审批模板（含 `Manager` 默认模板）

**第六步，登录后复核：** 主账号能登录、Worker 在线、数据源连通性测试通过、库映射列表正确、建一张测试工单走通全链路。

### 8.3 两条路的取舍

路径 B 省的是「重建配置」的时间，代价是**清理不彻底会把测试数据带进生产**，且 `dm_ds` 指向错误会直接连到测试库。
如果测试环境的配置量不大（数据源 < 20、库映射 < 20），**建议走路径 A**，配置量本来也是上线时该按生产重新确认的。

---

## 九、上线校验清单

按顺序走一遍，每项都要有可观察结果：

**启动前**

- [ ] JDK ≥ 17（`java -version`）
- [ ] MySQL 8.0 库已建，`SHOW CREATE DATABASE cdmgr` 显示 `utf8mb4` + `utf8mb4_general_ci`
- [ ] 账号能 `CREATE TABLE`（在测试库验一次即可）
- [ ] `jwt.secret` 已替换为随机值
- [ ] `conf/` 目录权限收敛（内含明文数据库口令），`chmod 600 conf/alone.properties`
- [ ] 服务器时区为 `Asia/Shanghai`

**启动中**

- [ ] 日志出现 `[DmAloneLauncher] Database status check: ...`，值为 `Initial` 或 `Upgrade`
- [ ] 向导页可访问（`/api/entry/init/defaultConfig` 返回字段定义）
- [ ] 迁移日志逐步推进，最终 `Initialization completed successfully.`
- [ ] 进程自动重启后进入完整应用，日志不再出现 `INIT mode`

**启动后**

- [ ] `dm_update_history` 中所有记录都应成功（数量取决于本次实际执行的脚本数，全新安装是一次性跑完整条链）：

  ```sql
  SELECT COUNT(*) AS total, SUM(success = 1) AS ok FROM dm_update_history;
  ```

- [ ] 主账号能登录，权限菜单正常（不是空白）
- [ ] 数据源新建 + 连通性测试通过
- [ ] 库映射页能新建服务与映射
- [ ] 建一张 `PRE_DDL` 测试工单，走 提交 → 自动审批 → 预检 → 执行 → 台账
- [ ] SQL 工作台能执行查询并返回结果（验证 WebSocket 通）
- [ ] 页面刷新不掉登录态（验证 JWT 与会话存储）

**回归失败时的回滚**

1. 停进程（`bin/shutdown.sh`）
2. 恢复 `conf/` 备份（至少 `alone.properties`）
3. 若数据库已变更，用导入前的整库备份还原
4. 重启并确认状态回到 `Ready` 或 `Initial`

> 迁移脚本一旦执行，**只能靠整库备份回滚**，不提供反向迁移。所以 §8.2 第二步的整库备份是硬性要求。

---

## 十、容易踩的坑

1. **手工建表导致迁移失败。** 不写 `dm_update_history` 就是埋雷，见 §1 第 3 点。
2. **排序规则用成 `utf8mb4_0900_ai_ci`。** MySQL 8 默认值就是它，向导校验只认 `utf8mb4_general_ci`，会直接拦住。
3. **JWT secret 用出厂值。** 仓库里公开的字符串，等于任何人可伪造会话。
4. **nginx 没配 WebSocket upgrade。** 表现是 SQL 执行、任务进度一直转圈，但接口 200。
5. **`client_max_body_size` 小于 64m。** 大 SQL 附件上传被 nginx 挡掉，前端只看到失败提示。
6. **集群模式先起 Sidecar。** AK/SK/WSN 来自 Console 初始化结果，顺序颠倒拿不到凭据。
7. **把 `dm_ds` 从测试环境原样带过去。** 线上会连到测试库并执行真实变更，风险最高的一条。
8. **`logs/` 空间不足。** `-XX:HeapDumpPath` 落在 `logs/`，OOM 时 hprof 可能数 GB。
9. **改了 `bin/app.conf` 的 `app.home`。** 它决定 `conf/`、`logs/`、`data/` 的实际位置，改错会导致配置读不到、直接进初始化模式。
10. **前端单独部署。** 不必也不该做——页面在 `clouddm-js.jar` 里，分开部署会与后端版本漂移。

---

## 十一、升级路径（后续版本）

升级不需要重新初始化：

1. 备份库（整库）
2. 停进程
3. 解压新版本安装包到新目录，把旧 `conf/` 与 `data/` 拷过去（**只拷配置与数据，不拷 `libs/`**）
4. 启动——`InitDBStatusDetector` 检测到 `dm_update_history` 有缺口，进 `Upgrade` 模式，只跑增量脚本
5. 用 §9 的校验清单回归

治理 v2 的迁移可以按版本号核验：

```sql
SELECT installed_rank, version, description, type, success, installed_on
FROM dm_update_history
WHERE version IN ('202609070001','202609110001','202609110002','202609110003')
ORDER BY installed_rank;
```

更细的灰度与核验步骤见 [`../governance/rollout-runbook.md`](../governance/rollout-runbook.md)。
