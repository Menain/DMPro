// ============================================================================
// CloudDM 多阶段构建的 bake 定义，配合 package/docker/Dockerfile 使用。
//
// 一次出三个镜像（三个 runtime 阶段共用同一个 builder，编译只跑一次）：
//
//   cd <仓库根目录>
//   docker buildx bake -f package/docker/docker-bake.hcl
//
// 只出单机版：
//   docker buildx bake -f package/docker/docker-bake.hcl alone
//
// 跨架构构建（需要 registry 或 --load；tar 导出请用 package.sh --docker）：
//   docker buildx bake -f package/docker/docker-bake.hcl --set '*.platform=linux/amd64'
// ============================================================================

variable "VERSION" {
  default = "local"
}

variable "IMAGE_NAMESPACE" {
  default = "clougence"
}

variable "BUILDER_IMAGE" {
  default = "cloudcanal-registry.cn-shanghai.cr.aliyuncs.com/clougence/eclipse-temurin:17-jre-noble"
}

// gradle.properties 默认 -Xmx8192m，内存不足的构建机下调
variable "GRADLE_JVMARGS" {
  default = "-Xmx8192m"
}

// 所有下载源（apt / Node / npm / Maven / Gradle）统一走这个镜像域名。
// mirrors.tencentyun.com 是腾讯云 VPC 内网域名，构建机不在 VPC 内时改成
// mirrors.cloud.tencent.com（公网）。
variable "MIRROR_HOST" {
  default = "mirrors.tencentyun.com"
}

group "default" {
  targets = ["alone", "console", "sidecar"]
}

target "_common" {
  context    = "."
  dockerfile = "package/docker/Dockerfile"
  args = {
    BUILDER_IMAGE     = "${BUILDER_IMAGE}"
    GRADLE_JVMARGS    = "${GRADLE_JVMARGS}"
    MIRROR_HOST       = "${MIRROR_HOST}"
  }
}

target "alone" {
  inherits = ["_common"]
  target   = "runtime-alone"
  tags     = ["${IMAGE_NAMESPACE}/cgdm-alone:${VERSION}"]
}

target "console" {
  inherits = ["_common"]
  target   = "runtime-console"
  tags     = ["${IMAGE_NAMESPACE}/cgdm-console:${VERSION}"]
}

target "sidecar" {
  inherits = ["_common"]
  target   = "runtime-sidecar"
  tags     = ["${IMAGE_NAMESPACE}/cgdm-sidecar:${VERSION}"]
}
