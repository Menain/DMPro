# dbms-ai-sql 安装与分发

## 包内容

```
dbms-ai-sql/
├── SKILL.md    # 规范、接口手册、调用说明（给 AI 读，也给人读）
├── dbms.py     # 签名客户端 + 版本自检/自更新，只依赖 Python 3.9+ 标准库
├── INSTALL.md  # 本文件
└── VERSION     # 版本号，与 SKILL.md frontmatter 一致
```

所有文件必须一起分发：`SKILL.md` 里所有取环境、查数据源、查表、提工单的流程都调用 `dbms.py`，只有 Markdown 时无法执行。本 skill 由 DBMS 平台直接提供，版本以下载包内的 `VERSION` 为准。

## 1. 配置凭据（所有 agent 通用）

```bash
export DBMS_HOST="https://dbms.redbearai-inc.com"   # 默认值即此地址，换域名时才需要设置
export DBMS_AK="<你的 AccessKeyId>"
export DBMS_SK="<你的 SecretKey>"
```

AK/SK 在**个人钉钉 OIDC 登录后的「个人资料 → 安全」**获取，每人一份、与个人权限绑定，不要共用账号。

验证安装：

```bash
python3 dbms.py envs
```

能列出环境 ID 即安装成功；Windows 上用 `python dbms.py envs`。

## 2. 安装（所有 agent 共用一个统一目录）

首次安装从 DBMS 平台直接下载（内网公开接口，不需要 AK/SK），再用客户端自带的 `install` 命令落位：

```bash
export DBMS_HOST="https://dbms.redbearai-inc.com"
curl -fL "$DBMS_HOST/api/skill/bundle" -o dbms-ai-sql.zip
unzip -q dbms-ai-sql.zip -d /tmp/dbms-ai-sql-install
python3 /tmp/dbms-ai-sql-install/dbms-ai-sql/dbms.py install
```

`install` 默认做三件事：

1. 把 4 个文件装到 `~/.dbms-skills/dbms-ai-sql/`（多客户端共用一份，避免多副本各自漂移）；
2. 创建 Claude Code 链接 `~/.claude/skills/dbms-ai-sql -> ~/.dbms-skills/dbms-ai-sql`；
3. 打印其他 agent 需要写入的指令指针文本。

常用参数：

```bash
python3 dbms.py install --no-claude-code                    # 只装目录，不建 Claude Code 链接
python3 dbms.py install --target /opt/dbms-ai-sql          # 指定安装目录
python3 dbms.py install --force                            # 替换已有链接/目录（目录先备份）
```

Claude Code 默认从以下位置发现 skill：

| 范围 | 路径 |
| --- | --- |
| 个人级（所有项目可用） | `~/.claude/skills/dbms-ai-sql/`（`install` 自动创建） |
| 项目级（随仓库共享） | `<项目根>/.claude/skills/dbms-ai-sql/`（可自行软链到统一目录） |

安装后先配置凭据（第 1 节），再执行 `python3 ~/.dbms-skills/dbms-ai-sql/dbms.py envs` 验证。

## 3. 其他 agent

不同 agent 对 skill 目录的支持和路径随版本变化，安装前以目标 agent 的官方文档为准，分两种情况：

**支持 Agent Skills 目录格式**：把该 agent 的 skill / rules 目录软链到统一目录 `~/.dbms-skills/dbms-ai-sql/`，保持 `SKILL.md` 在目录根部、`dbms.py` 与它同级。

**不支持 skill 目录**：在项目指令文件里加一条指向统一目录的指针：

| agent 机制 | 文件 |
| --- | --- |
| 通用 / Codex 类 | `AGENTS.md` |
| Claude Code | `CLAUDE.md` |
| Gemini CLI | `GEMINI.md` |
| Cursor | `.cursor/rules/*.mdc` |
| GitHub Copilot | `.github/copilot-instructions.md` |

内容示例：

```text
涉及本项目数据库查询、SQL 变更、建表/改表、提工单、线上排障时，
先完整阅读 ~/.dbms-skills/dbms-ai-sql/SKILL.md，并按其流程用
python3 ~/.dbms-skills/dbms-ai-sql/dbms.py 获取真实库信息，不要凭空猜测 schema。
使用前先运行 python3 ~/.dbms-skills/dbms-ai-sql/dbms.py check-update，有新版本则 self-update。
```

## 4. 版本检查与升级

skill 由 DBMS 平台直接分发，不需要外部市场。平台提供两个公开接口：

| 接口 | 用途 |
| --- | --- |
| `GET /api/skill/version` | 最新版本号、文件清单、包摘要 |
| `GET /api/skill/bundle` | 下载整个包的 zip |
| `GET /api/skill/files/{name}` | 单独查看 `SKILL.md`、`dbms.py`、`INSTALL.md`、`VERSION` |

日常只需用客户端：

```bash
python3 dbms.py version        # 本地版本
python3 dbms.py check-update   # 对比服务端最新版本
python3 dbms.py self-update    # 有新版本时下载并整目录替换
python3 dbms.py install        # 首次安装或迁移到统一目录
```

`self-update` 会校验服务端的 `bundleSha256`，然后替换 `SKILL.md` / `dbms.py` / `INSTALL.md` / `VERSION` 四个文件（`VERSION` 最后写入）。更新完成后重新读取 `SKILL.md` 再继续任务。不要手工只替换其中一个文件。

如果之前把 skill 直接放在 `~/.claude/skills/dbms-ai-sql/`（实际目录而不是链接），执行 `python3 dbms.py install --force` 会把该目录备份为 `dbms-ai-sql.bak-<时间戳>` 并改为指向统一目录的链接；之后所有 agent 共用同一份，只更新一次。

平台未部署分发接口时，`check-update` 只打印警告，不阻塞业务；此时按团队原有的 zip / 仓库方式更新。

### 服务端在线更新（只改 skill 内容时）

控制台优先读取运行目录旁的 `skills/dbms-ai-sql/`（后端工作目录为 `backend/`，即部署根目录下的 `skills/dbms-ai-sql/`），也可用 `-Dclouddm.skill.dir=/path/to/skills/dbms-ai-sql` 显式指定。目录内四个文件齐全时覆盖 classpath 内置副本，并按键的大小与修改时间判断是否变化。因此只改 skill 内容时：

1. 更新 `VERSION` 与 `SKILL.md` frontmatter 的 `version:`；
2. 把四个文件一起同步到服务器的 `skills/dbms-ai-sql/`（例如 `rsync`，不要只替换其中一个）；
3. 不需要重新构建或重启服务，下一次 `GET /api/skill/version` 即返回新版本，客户端可直接 `self-update`。

注意：目录不完整（缺任意一个文件）时会被忽略并退回 classpath 内置副本；没有该目录的部署仍需重新构建并重启。

## 5. 安全

- 包内不含任何凭据；AK/SK 只从环境变量读取。
- 不要把个人 AK/SK 写进文档、示例、工单或聊天记录。
- `DEFAULT_HOST` 指向公司内网域名，仅用于内部共享。