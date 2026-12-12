# ============================================================================
# CloudDM 多阶段构建镜像
#
#   阶段 builder       : 容器内完成前端打包 + 后端编译 + tgz 出包
#   阶段 runtime-alone : 单机版运行镜像（控制台 + Sidecar + 内置驱动，单进程）
#   阶段 runtime-console: 集群版控制台
#   阶段 runtime-sidecar: 集群版执行节点
#
# 构建上下文必须是**仓库根目录**（不是 package/docker/），因为 builder 需要
# backend/、frontend/、package/ 全部源码：
#
#   docker build -f package/docker/Dockerfile --target runtime-alone -t cgdm-alone:dev .
#   docker build -f package/docker/Dockerfile --target runtime-console -t cgdm-console:dev .
#   docker build -f package/docker/Dockerfile --target runtime-sidecar -t cgdm-sidecar:dev .
#
# 只出单机版时加 --build-arg PKG_TARGETS=alone，只打 cgdm-alone.tar.gz，
# 跳过 console/sidecar 的出包（构建时间显著缩短）：
#   docker build -f package/docker/Dockerfile --target runtime-alone \
#       --build-arg PKG_TARGETS=alone -t cgdm-alone:dev .
#
# 三个 runtime 阶段共用同一个 builder 阶段，一次构建只编译一遍；PKG_TARGETS
# 默认 all，只有显式传入时才收窄出包范围。
#
# 所有下载源默认走腾讯云内网镜像，由 MIRROR_HOST 统一控制：
#   apt（ubuntu / ubuntu-ports）   https://$MIRROR_HOST/ubuntu(-ports)
#   Node.js                        https://$MIRROR_HOST/nodejs-release
#   npm registry                   https://$MIRROR_HOST/npm/
#   Maven 依赖 / Gradle 插件        https://$MIRROR_HOST/nexus/repository/{maven-public,gradle-plugins}
#   Gradle 发行版                   https://$MIRROR_HOST/gradle
#   内置 JDBC 驱动                 同 Maven 依赖
#
# mirrors.tencentyun.com 仅在腾讯云 VPC 内可解析。构建机不在 VPC 内时改用公网域名：
#   --build-arg MIRROR_HOST=mirrors.cloud.tencent.com
# ============================================================================

# 镜像仓库只同步了 jre 版本，没有 17-jdk-noble。构建阶段复用同一个基础镜像并装 JDK，
# 若内网仓库中有 JDK 镜像，可用 --build-arg BUILDER_IMAGE=... 覆盖以省掉 apt 安装。
ARG JDK_IMAGE=cloudcanal-registry.cn-shanghai.cr.aliyuncs.com/clougence/eclipse-temurin:17-jre-noble
ARG BUILDER_IMAGE=${JDK_IMAGE}
ARG MIRROR_HOST=mirrors.tencentyun.com

# ============================================================================
# 阶段一：构建
# ============================================================================
FROM ${BUILDER_IMAGE} AS builder

ARG DEBIAN_FRONTEND=noninteractive
ARG MIRROR_HOST
ARG NODE_VERSION=22.22.1
# gradle.properties 默认 -Xmx8192m；构建机内存不足时用 --build-arg 下调
ARG GRADLE_JVMARGS=-Xmx8192m
# 出包目标：all（默认）| alone | console | sidecar，也可用逗号列表。
# 单服务构建时收窄范围可跳过其他服务的出包与运行镜像专用模块的编译。
ARG PKG_TARGETS=all

# apt 源换成腾讯云镜像。基础镜像是 deb822 格式的 /etc/apt/sources.list.d/ubuntu.sources，
# 里面同时有 archive.ubuntu.com 与 security.ubuntu.com 两个域名，arm64 则是 ports.ubuntu.com。
# 这些域名在腾讯云内网不可达，必须在 apt-get update 之前替换掉。
RUN set -eux; \
    base="https://${MIRROR_HOST}/ubuntu"; \
    case "$(dpkg --print-architecture)" in arm64|armhf) base="https://${MIRROR_HOST}/ubuntu-ports" ;; esac; \
    for f in $(find /etc/apt -type f \( -name '*.sources' -o -name '*.list' \)); do \
        sed -i -E "s#https?://(archive|security|ports)\.ubuntu\.com/ubuntu(-ports)?#${base}#g" "$f"; \
    done; \
    apt-get update \
    && apt-get install -y --no-install-recommends \
        ca-certificates curl fontconfig tzdata openjdk-17-jdk-headless \
    && rm -rf /var/lib/apt/lists/* \
    # 基础镜像自带 JRE，apt 装的 JDK 落在 /usr/lib/jvm/java-17-openjdk-<arch>，
    # 架构不同目录名不同，这里软链成固定路径供 JAVA_HOME 使用。
    && ln -sfn "$(dirname "$(dirname "$(readlink -f /usr/bin/javac)")")" /opt/jdk17 \
    && /opt/jdk17/bin/javac -version

# 编译需要 javac，覆盖基础镜像指向自带 JRE 的 JAVA_HOME。
ENV JAVA_HOME=/opt/jdk17
ENV PATH=${JAVA_HOME}/bin:${PATH}

# npm 与 Node 包管理器的下载源。NPM_CONFIG_REGISTRY 优先级高于 frontend/.npmrc，
# 后者写的是 registry.npmmirror.com，内网不可达。
# npm 默认的 replace-registry-host=npmjs 只重写 registry.npmjs.org 的地址，
# 不会改写 package-lock.json 里已经写死的 npmmirror 地址，必须显式设为 always，
# 否则 npm ci 仍会按锁文件里的域名下载。
ENV NPM_CONFIG_REGISTRY=https://${MIRROR_HOST}/npm/
ENV NPM_CONFIG_REPLACE_REGISTRY_HOST=always
ENV NPM_CONFIG_UPDATE_NOTIFIER=false

# Node.js 只用于前端 npm 构建，安装在 /usr/local 以便 frontend/build.gradle 的
# resolveNodeBinDir 能在 /usr/local/bin 找到 npm/node。
RUN set -eux; \
    arch="$(dpkg --print-architecture)"; \
    case "$arch" in \
        amd64) node_arch=x64 ;; \
        arm64) node_arch=arm64 ;; \
        *) echo "unsupported arch: $arch" >&2; exit 1 ;; \
    esac; \
    curl -fsSL "https://${MIRROR_HOST}/nodejs-release/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-${node_arch}.tar.gz" -o /tmp/node.tar.gz; \
    tar -xzf /tmp/node.tar.gz -C /usr/local --strip-components=1; \
    rm -f /tmp/node.tar.gz; \
    node -v; npm -v

WORKDIR /src
COPY . /src

# Gradle 发行版走腾讯云镜像（仓库里默认指向 mirrors.cloud.tencent.com，内网要换域名）。
# 只替换主机名，保留原版本号与 https\:// 的转义写法。
RUN sed -i "s#mirrors\.cloud\.tencent\.com#${MIRROR_HOST}#g" /src/backend/gradle/wrapper/gradle-wrapper.properties

# 与 package/package.sh --build 完全一致的构建命令：
#   -Ptarget=all        引入 pkg-alone / pkg-console / pkg-sidecar / pkg-builtin-drivers
#   -Pprofile=output    「tgz」任务仅在 profile 非空时生效
#   -PbuildFrontend=true 触发 frontend/build.gradle 的 npmBuild（npm run build:release）
#
# --init-script 把 mavenCentral() / gradlePluginPortal() / 内置驱动下载源整体重定向到
# 腾讯云镜像，主构建与 buildSrc 两个 Gradle 构建都覆盖到；仓库里的 buildSrc 不改，
# 本地开发仍走 mavenCentral()。
#
# 三个 cache mount 把 gradle 依赖、npm 下载缓存与内置驱动 bundle 挡在层外，
# 重复构建不会重新下载（内置驱动约 155MB，前端依赖约 1.4GB）。
# 不缓存 frontend/node_modules：npmBuild 依赖的 npmInstall 在有 package-lock 时走
# `npm ci`，它会先清空该目录，缓存它没有收益。
#
# bundle 缓存挂在 `.cache` 这个**父目录**上，不能直接挂 bundle 目录本身：
# generateBuiltinDrivers 的 doFirst 会 `delete outputDir` 再重建，
# 而挂载点本身是删不掉的（rm -rf 报 "Device or resource busy"），
# 挂在父目录、把 bundle 放在其下即可正常删除重建，缓存的依然是同一份数据。
# bundle 的新位置通过 build.gradle 已支持的 CG_BUILTIN_DRIVERS_BUNDLE_DIR 传入。
ENV CG_BUILTIN_DRIVERS_BUNDLE_DIR=/src/package/pkg/builtin-drivers/.cache/bundle

RUN --mount=type=cache,target=/root/.gradle,sharing=locked \
    --mount=type=cache,target=/root/.npm,sharing=locked \
    --mount=type=cache,target=/src/package/pkg/builtin-drivers/.cache,sharing=locked \
    set -eux; \
    cd /src; \
    case "${PKG_TARGETS}" in \
        all) services="alone console sidecar" ;; \
        *)   services="$(echo "${PKG_TARGETS}" | tr ',' ' ')" ;; \
    esac; \
    tasks=""; \
    for svc in $services; do \
        if [ "$svc" = "builtin-drivers" ]; then continue; fi; \
        tasks="$tasks :pkg-${svc}:tgz"; \
    done; \
    if [ -z "$tasks" ]; then echo "PKG_TARGETS=${PKG_TARGETS} selects no tgz target" >&2; exit 1; fi; \
    ./backend/gradlew -p /src/backend \
        --init-script /src/package/docker/gradle/tencent-mirrors.gradle \
        -Dcgdm.mirrorHost="${MIRROR_HOST}" \
        -Dorg.gradle.jvmargs="${GRADLE_JVMARGS}" \
        -Ptarget="${PKG_TARGETS}" -Pprofile=output -PbuildFrontend=true \
        $tasks \
        -x test --rerun-tasks --parallel --max-workers=8

# 出包结果校验：所选服务的 tgz 缺失即让镜像构建失败，而不是把残缺产物带到运行阶段。
RUN set -eux; \
    case "${PKG_TARGETS}" in \
        all) services="alone console sidecar" ;; \
        *)   services="$(echo "${PKG_TARGETS}" | tr ',' ' ')" ;; \
    esac; \
    for svc in $services; do \
        if [ "$svc" = "builtin-drivers" ]; then continue; fi; \
        test -f "/src/package/pkg/${svc}/build/dist/cgdm-${svc}.tar.gz"; \
    done; \
    ls -lh /src/package/pkg/*/build/dist/cgdm-*.tar.gz

# ============================================================================
# 阶段二：单机版运行镜像
# ============================================================================
FROM ${JDK_IMAGE} AS runtime-alone

ARG DEBIAN_FRONTEND=noninteractive
ARG MIRROR_HOST

# 内置 MySQL 8.0 随镜像提供；只连外置库时可用 MYSQL_EMBEDDED=false 关闭，
# 这两个包仍保留是为了让镜像同时支持两种模式。追求最小体积可自行删掉。
RUN set -eux; \
    base="https://${MIRROR_HOST}/ubuntu"; \
    case "$(dpkg --print-architecture)" in arm64|armhf) base="https://${MIRROR_HOST}/ubuntu-ports" ;; esac; \
    for f in $(find /etc/apt -type f \( -name '*.sources' -o -name '*.list' \)); do \
        sed -i -E "s#https?://(archive|security|ports)\.ubuntu\.com/ubuntu(-ports)?#${base}#g" "$f"; \
    done; \
    apt-get update \
    && apt-get install -y --no-install-recommends \
        ca-certificates curl fontconfig tzdata vim \
        mysql-server-core-8.0 mysql-client-core-8.0 \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r mysql \
    && useradd -r -g mysql -s /usr/sbin/nologin mysql \
    && mkdir -p /docker-entrypoint-init /var/lib/mysql /var/lib/mysql-files /run/mysqld \
    && chown -R mysql:mysql /var/lib/mysql /var/lib/mysql-files /run/mysqld

# Web 服务端口（配置项 server.port）
ENV APP_WEB_PORT=8222
# JWT 密钥（配置项 jwt.secret）；出厂值在仓库里公开，上线必须覆盖
ENV APP_WEB_JWT=jwt67843ad4s118123ycgve45uk12ghd3vli4u510fd9z35hec2hegre876n1g3sa8s2o
# rsocket 服务名（配置项 clouddm.rsocket.dns）
ENV APP_SERVE_NAME=127.0.0.1
# rsocket 端口（配置项 clouddm.rsocket.console.port）
ENV APP_SERVE_PORT=8008
# 内置 MySQL 开关；false 表示使用 DB_HOST 指向的外置库
ENV MYSQL_EMBEDDED=true
ENV MYSQL_ROOT_PASSWORD=123456
ENV MYSQL_DATADIR=/var/lib/mysql
ENV DB_HOST=127.0.0.1
ENV DB_PORT=3306
ENV DB_DATABASE=cdmgr
ENV DB_USERNAME=root
# 允许跨域访问 API 的浏览器来源（配置项 console.config.cross.origins）
ENV CONSOLE_CROSS_ORIGINS=*
# 是否上报安装信息（配置项 clouddm.report.enabled），内网部署可设为 false
ENV REPORT_ENABLED=true
# 是否检查新版本（配置项 clouddm.upgrade.enabled），内网部署可设为 false
ENV UPGRADE_ENABLED=true

# 运行阶段只取安装包：bin/ 启动脚本 + libs/*.jar + plugins/ + built-in-drivers/，
# 不含 JDK 构建产物、Gradle 缓存、Node 与前端源码。
COPY --from=builder /src/package/pkg/alone/build/dist/cgdm-alone.tar.gz /tmp/cgdm-alone.tar.gz
RUN tar -xzf /tmp/cgdm-alone.tar.gz -C /root && rm -f /tmp/cgdm-alone.tar.gz

COPY package/docker/shared/alone/alone.properties /docker-entrypoint-init/copy_alone.properties
COPY package/docker/shared/alone/init.sh /docker-entrypoint-init/init.sh
RUN chmod +x /docker-entrypoint-init/init.sh \
    && rm -rf /root/cgdm/alone/logs \
    && mkdir -p /root/cgdm/alone/logs \
    && rm -f /root/cgdm/alone/conf/alone.properties \
    && mkdir -p /root/default_conf \
    && cp -a /root/cgdm/alone/conf/. /root/default_conf/

ENTRYPOINT ["/docker-entrypoint-init/init.sh"]
WORKDIR /root

# ============================================================================
# 阶段三：集群版控制台
# ============================================================================
FROM ${JDK_IMAGE} AS runtime-console

ARG DEBIAN_FRONTEND=noninteractive
ARG MIRROR_HOST

RUN set -eux; \
    base="https://${MIRROR_HOST}/ubuntu"; \
    case "$(dpkg --print-architecture)" in arm64|armhf) base="https://${MIRROR_HOST}/ubuntu-ports" ;; esac; \
    for f in $(find /etc/apt -type f \( -name '*.sources' -o -name '*.list' \)); do \
        sed -i -E "s#https?://(archive|security|ports)\.ubuntu\.com/ubuntu(-ports)?#${base}#g" "$f"; \
    done; \
    apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl fontconfig tzdata vim \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /docker-entrypoint-init

ENV APP_WEB_PORT=8222
ENV APP_WEB_JWT=jwt67843ad4s118123ycgve45uk12ghd3vli4u510fd9z35hec2hegre876n1g3sa8s2o
ENV APP_SERVE_NAME=127.0.0.1
ENV APP_SERVE_PORT=8008
# 元数据库连接，compose 中必须覆盖
ENV DB_HOST=
ENV DB_PORT=3306
ENV DB_DATABASE=cdmgr
ENV DB_USERNAME=
ENV CONSOLE_CROSS_ORIGINS=*
# 是否上报安装信息（配置项 clouddm.report.enabled），内网部署可设为 false
ENV REPORT_ENABLED=true
# 是否检查新版本（配置项 clouddm.upgrade.enabled），内网部署可设为 false
ENV UPGRADE_ENABLED=true

COPY --from=builder /src/package/pkg/console/build/dist/cgdm-console.tar.gz /tmp/cgdm-console.tar.gz
RUN tar -xzf /tmp/cgdm-console.tar.gz -C /root && rm -f /tmp/cgdm-console.tar.gz

COPY package/docker/shared/console/console.properties /docker-entrypoint-init/copy_console.properties
COPY package/docker/shared/console/init.sh /docker-entrypoint-init/init.sh
RUN chmod +x /docker-entrypoint-init/init.sh \
    && rm -rf /root/cgdm/console/logs \
    && mkdir -p /root/cgdm/console/logs \
    && rm -f /root/cgdm/console/conf/console.properties \
    && mkdir -p /root/default_conf \
    && cp -a /root/cgdm/console/conf/. /root/default_conf/

ENTRYPOINT ["/docker-entrypoint-init/init.sh"]
WORKDIR /root

# ============================================================================
# 阶段四：集群版执行节点
# ============================================================================
FROM ${JDK_IMAGE} AS runtime-sidecar

ARG DEBIAN_FRONTEND=noninteractive
ARG MIRROR_HOST

RUN set -eux; \
    base="https://${MIRROR_HOST}/ubuntu"; \
    case "$(dpkg --print-architecture)" in arm64|armhf) base="https://${MIRROR_HOST}/ubuntu-ports" ;; esac; \
    for f in $(find /etc/apt -type f \( -name '*.sources' -o -name '*.list' \)); do \
        sed -i -E "s#https?://(archive|security|ports)\.ubuntu\.com/ubuntu(-ports)?#${base}#g" "$f"; \
    done; \
    apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl fontconfig tzdata vim \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /docker-entrypoint-init

# Sidecar 的 Web 端口（配置项 server.port）
ENV APP_WEB_PORT=8080
# AK/SK/WSN 由控制台初始化后生成，不能沿用模板里的示例值
ENV DM_CLIENT_AK=
ENV DM_CLIENT_SK=
ENV DM_CLIENT_WSN=
# 控制台地址与 rsocket 端口
ENV APP_SERVE_NAME=
ENV APP_SERVE_PORT=8008

COPY --from=builder /src/package/pkg/sidecar/build/dist/cgdm-sidecar.tar.gz /tmp/cgdm-sidecar.tar.gz
RUN tar -xzf /tmp/cgdm-sidecar.tar.gz -C /root && rm -f /tmp/cgdm-sidecar.tar.gz

COPY package/docker/shared/sidecar/sidecar.properties /docker-entrypoint-init/copy_sidecar.properties
COPY package/docker/shared/sidecar/global_conf.properties /docker-entrypoint-init/copy_global_conf.properties
COPY package/docker/shared/sidecar/init.sh /docker-entrypoint-init/init.sh
COPY package/docker/shared/sidecar/checker.sh /root/cgdm/sidecar/bin/checker.sh
RUN chmod +x /docker-entrypoint-init/init.sh /root/cgdm/sidecar/bin/checker.sh \
    && rm -rf /root/cgdm/sidecar/logs \
    && mkdir -p /root/cgdm/sidecar/logs \
    && rm -f /root/cgdm/sidecar/conf/sidecar.properties \
    && rm -f /root/cgdm/sidecar/conf/global_conf.properties \
    && mkdir -p /root/default_conf \
    && cp -a /root/cgdm/sidecar/conf/. /root/default_conf/

ENTRYPOINT ["/docker-entrypoint-init/init.sh"]
WORKDIR /root
