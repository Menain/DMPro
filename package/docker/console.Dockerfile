# Multi-arch Dockerfile for the CloudDM Console service.
# Build context expected layout:
#   <ctx>/cgdm-console.tar.gz
#   <ctx>/shared/console/{console.properties,init.sh}
FROM cloudcanal-registry.cn-shanghai.cr.aliyuncs.com/clougence/eclipse-temurin:17-jre-noble

ARG DEBIAN_FRONTEND=noninteractive
# 所有下载源走腾讯云镜像；mirrors.tencentyun.com 仅在 VPC 内可解析，
# 外部构建机用 --build-arg MIRROR_HOST=mirrors.cloud.tencent.com 覆盖。
ARG MIRROR_HOST=mirrors.tencentyun.com

# 基础镜像的 apt 源指向 archive/security.ubuntu.com（arm64 为 ports.ubuntu.com），
# 在腾讯云内网不可达，必须在 apt-get update 之前替换。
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

# CloudDM Web Service Port (config: server.port)
ENV APP_WEB_PORT=8222
# CloudDM Web JWT secret (config: jwt.secret)
ENV APP_WEB_JWT=jwt67843ad4s118123ycgve45uk12ghd3vli4u510fd9z35hec2hegre876n1g3sa8s2o
# CloudDM HA Service Name (config: clouddm.rsocket.dns)
ENV APP_SERVE_NAME=127.0.0.1
# Sidecar Service Port (config: clouddm.rsocket.console.port)
ENV APP_SERVE_PORT=8008
# metadata database; docker-compose should override these for packaged deployment
ENV DB_HOST=
ENV DB_PORT=3306
ENV DB_DATABASE=cdmgr
ENV DB_USERNAME=
# Allowed browser origins for cross-site requests (config: console.config.cross.origins)
ENV CONSOLE_CROSS_ORIGINS=*

ADD cgdm-console.tar.gz /root/
COPY shared/console/console.properties /docker-entrypoint-init/copy_console.properties
COPY shared/console/init.sh /docker-entrypoint-init/init.sh
RUN chmod +x /docker-entrypoint-init/init.sh \
    && rm -rf /root/cgdm/console/logs \
    && mkdir -p /root/cgdm/console/logs \
    && rm -f /root/cgdm/console/conf/console.properties \
    && mkdir -p /root/default_conf \
    && cp -a /root/cgdm/console/conf/. /root/default_conf/

ENTRYPOINT ["/docker-entrypoint-init/init.sh"]
WORKDIR /root
