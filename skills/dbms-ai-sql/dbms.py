#!/usr/bin/env python3
"""DBMS OpenAPI 命令行客户端(7 参数签名)。

    export DBMS_HOST="https://dbms.redbearai-inc.com"
    export DBMS_AK="<AccessKeyId>"
    export DBMS_SK="<SecretKey>"

未设置 DBMS_HOST 时使用下面的 DEFAULT_HOST(默认 https://dbms.redbearai-inc.com)。

子命令见 `python3 dbms.py --help`。
"""

import argparse
import base64
import hashlib
import hmac
import io
import json
import os
import shutil
import sys
import tempfile
import time
import uuid
import zipfile
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError

DEFAULT_HOST = "https://dbms.redbearai-inc.com"

QUERY_PATH = "/api/open/query/syncQuery"
LEVELS_PATH = "/api/open/datasource/listLevels"
LEAF_PATH = "/api/open/datasource/listLeaf"
DS_PATH = "/api/open/datasource/listDs"
OWNERS_PATH = "/api/open/dbchange/ownership/list"
PAIRS_PATH = "/api/open/dbchange/pairs"
TICKETS_PATH = "/api/open/dbchange/tickets"
TICKET_SUBMIT_PATH = "/api/open/dbchange/tickets/submit"
TICKET_DETAIL_PATH = "/api/open/dbchange/tickets/detail"
TICKET_STMT_PATH = "/api/open/dbchange/tickets/statements"

# skill 自更新（平台公开接口，无需 AK/SK）
SKILL_VERSION_PATH = "/api/skill/version"
SKILL_BUNDLE_PATH = "/api/skill/bundle"

# 多客户端统一安装位置；各 agent 通过指令文件指针复用同一份。
DEFAULT_INSTALL_DIR = "~/.dbms-skills/dbms-ai-sql"
DEFAULT_CLAUDE_DIR = "~/.claude/skills/dbms-ai-sql"

# 签名层认证失败: HTTP 状态码即错误码, body 为 {}
AUTH_ERROR_HINTS = {
    497: "签名错误: BodyDigest / Path / HttpMethod / Timestamp(毫秒) / nonce 重复",
    498: "AccessKeyId 不存在",
    499: "公共参数缺失",
}


class DbmsError(RuntimeError):
    pass


def pct(value):
    """签名用的 percent-encoding。quote 不产生 '+' 和 '*',也不转义 '~'。"""
    return quote(str(value), safe="")


def credentials():
    ak = os.environ.get("DBMS_AK")
    sk = os.environ.get("DBMS_SK")
    if not ak or not sk:
        raise DbmsError("缺少 DBMS_AK / DBMS_SK 环境变量。AK/SK 在 个人资料-安全 里获取。")
    return ak, sk


def host():
    return (os.environ.get("DBMS_HOST") or DEFAULT_HOST).rstrip("/")


def call(path, payload=None, timeout=120):
    """按 7 参数签名调用 /api/open/*,返回响应信封的 data。"""
    ak, sk = credentials()
    body = json.dumps(payload if payload is not None else {}, ensure_ascii=False,
                      separators=(",", ":")).encode("utf-8")

    params = {
        "AccessKeyId": ak,
        "SignatureMethod": "HmacSHA1",
        "SignatureNonce": str(uuid.uuid4()),
        "Timestamp": str(int(time.time() * 1000)),
        "BodyDigest": hashlib.sha256(body).hexdigest(),
    }

    signed = dict(params)
    signed["HttpMethod"] = "POST"
    signed["Path"] = path
    sorted_qs = "&".join("{}={}".format(pct(k), pct(v)) for k, v in sorted(signed.items()))
    string_to_sign = pct(sorted_qs)
    params["Signature"] = base64.b64encode(
        hmac.new(sk.encode(), string_to_sign.encode(), hashlib.sha1).digest()
    ).decode()

    url = "{}{}?{}".format(host(), path, urlencode(params))
    request = Request(url, data=body, method="POST",
                      headers={"Content-Type": "application/json"})
    try:
        with urlopen(request, timeout=timeout) as response:
            raw = response.read().decode("utf-8")
    except HTTPError as e:
        detail = e.read().decode("utf-8", "replace")
        raise DbmsError("HTTP {} ({})\n{}".format(
            e.code, AUTH_ERROR_HINTS.get(e.code, "检查 BodyDigest / Path / Timestamp 是否为毫秒"), detail or "{}"))
    except URLError as e:
        raise DbmsError("连接失败: {}".format(e.reason))

    try:
        envelope = json.loads(raw)
    except json.JSONDecodeError:
        raise DbmsError("响应不是 JSON: {}".format(raw[:500]))

    # /api/open/* 成功信封: {"code": "1", "msg": "request success", "data": ...}
    if str(envelope.get("code")) != "1":
        raise DbmsError("业务失败 code={} msg={} requestId={}".format(
            envelope.get("code"), envelope.get("msg"), envelope.get("requestId")))
    return envelope.get("data")


# --------------------------------------------------------------------------- skill 版本与自更新

SKILL_FILES = ("SKILL.md", "dbms.py", "INSTALL.md", "VERSION")


def skill_root():
    return os.path.dirname(os.path.realpath(__file__))


def read_version(dirpath):
    try:
        with open(os.path.join(dirpath, "VERSION"), "r", encoding="utf-8") as handle:
            return handle.read().strip() or "0.0.0"
    except OSError:
        return "0.0.0"


def local_version():
    return read_version(skill_root())


def version_key(text):
    parts = []
    for piece in str(text).strip().split("."):
        digits = "".join(ch for ch in piece if ch.isdigit())
        parts.append(int(digits) if digits else 0)
    while len(parts) < 3:
        parts.append(0)
    return tuple(parts)


def public_get(path, timeout=30):
    """GET 平台公开接口（/api/skill/*），不需要 AK/SK。"""
    request = Request("{}{}".format(host(), path), method="GET",
                      headers={"Accept": "application/json", "User-Agent": "dbms-ai-sql"})
    try:
        with urlopen(request, timeout=timeout) as response:
            return response.read()
    except HTTPError as e:
        if e.code == 404:
            raise DbmsError("当前 DBMS 未提供 skill 分发接口（{}）".format(path))
        raise DbmsError("HTTP {} ({})".format(e.code, path))
    except URLError as e:
        raise DbmsError("连接失败: {}".format(e.reason))


def remote_skill_meta():
    raw = public_get(SKILL_VERSION_PATH).decode("utf-8")
    try:
        envelope = json.loads(raw)
    except json.JSONDecodeError:
        raise DbmsError("版本接口返回的不是 JSON: {}".format(raw[:200]))
    if str(envelope.get("code")) != "1":
        raise DbmsError("版本查询失败 code={} msg={}".format(envelope.get("code"), envelope.get("msg")))
    return envelope.get("data") or {}


def cmd_version(_args):
    print(local_version())


def cmd_check_update(_args):
    local = local_version()
    try:
        meta = remote_skill_meta()
    except DbmsError as e:
        print("警告: 无法检查 skill 更新（{}），继续使用本地版本 {}".format(e, local), file=sys.stderr)
        return
    remote = str(meta.get("version") or "0.0.0")
    if version_key(remote) > version_key(local):
        print("skill 可更新: 本地 {} -> 服务端 {}".format(local, remote))
        print("执行更新: python3 dbms.py self-update")
    else:
        print("skill 已是最新版本 {}".format(local))


def install_files(source, target):
    """把 source 中的 skill 文件逐项原子替换到 target；VERSION 最后写。"""
    os.makedirs(target, exist_ok=True)
    names = [name for name in SKILL_FILES if name != "VERSION"]
    names.append("VERSION")
    for name in names:
        src = os.path.join(source, name)
        if not os.path.isfile(src):
            continue
        dst = os.path.join(target, name)
        staging = dst + ".new"
        shutil.copyfile(src, staging)
        os.replace(staging, dst)


def cmd_self_update(_args):
    local = local_version()
    meta = remote_skill_meta()
    remote = str(meta.get("version") or "0.0.0")
    if version_key(remote) <= version_key(local):
        print("skill 已是最新版本 {}".format(local))
        return

    bundle = public_get(SKILL_BUNDLE_PATH, timeout=120)
    expected = meta.get("bundleSha256")
    if expected:
        actual = hashlib.sha256(bundle).hexdigest()
        if actual != expected:
            raise DbmsError("下载包校验失败，未更新本地文件")
    else:
        print("警告: 服务端未提供包摘要，跳过校验", file=sys.stderr)

    root = skill_root()
    with tempfile.TemporaryDirectory() as tmp:
        try:
            with zipfile.ZipFile(io.BytesIO(bundle)) as archive:
                archive.extractall(tmp)
        except zipfile.BadZipFile:
            raise DbmsError("下载包不是有效的 zip，未更新本地文件")
        source = None
        for dirpath, _dirs, files in os.walk(tmp):
            if "SKILL.md" in files and "dbms.py" in files:
                source = dirpath
                break
        if source is None:
            raise DbmsError("下载包缺少 SKILL.md / dbms.py，未更新本地文件")
        install_files(source, root)
    print("skill 已从 {} 更新到 {}；请重新读取 SKILL.md 后继续".format(local, remote))


def link_claude_code(link, target, force):
    parent = os.path.dirname(link)
    os.makedirs(parent, exist_ok=True)
    if os.path.islink(link):
        if os.path.realpath(link) == os.path.realpath(target):
            print("Claude Code 链接已就绪: {}".format(link))
            return
        if not force:
            print("警告: {} 已指向 {}，未修改；加 --force 可替换".format(link, os.path.realpath(link)))
            return
        os.unlink(link)
    elif os.path.exists(link):
        if not force:
            print("警告: {} 已是实际目录，未修改；加 --force 会备份并改为链接".format(link))
            return
        backup = "{}.bak-{}".format(link, time.strftime("%Y%m%d%H%M%S"))
        os.rename(link, backup)
        print("原目录已备份到 {}".format(backup))
    try:
        os.symlink(target, link)
        print("Claude Code 链接已创建: {} -> {}".format(link, target))
    except OSError as e:
        print("警告: 创建链接失败（{}）；请手动把 {} 复制到 {}".format(e, target, link))


def print_agent_pointers(target):
    pointer = ("涉及数据库查询、SQL 变更、建表/改表、提工单、线上排障时，先完整阅读 {0}/SKILL.md 并按其流程执行；"
               "使用前先运行 python3 {0}/dbms.py check-update，有新版本则 self-update。").format(target)
    print("")
    print("其他 agent 在项目指令文件中加入以下指针（同一目录只维护一份，更新一次全部生效）：")
    print("  AGENTS.md / GEMINI.md / .cursor/rules/dbms-ai-sql.mdc / .github/copilot-instructions.md")
    print("  " + pointer)


def cmd_install(args):
    source = skill_root()
    target = os.path.abspath(os.path.expanduser(args.target or DEFAULT_INSTALL_DIR))
    if os.path.realpath(source) != os.path.realpath(target):
        source_version = local_version()
        target_version = read_version(target) if os.path.isdir(target) else "0.0.0"
        if version_key(target_version) > version_key(source_version) and not args.force:
            print("警告: 目标目录已是更新的版本 {}，未覆盖（当前包 {}）；加 --force 可强制替换".format(
                target_version, source_version))
        else:
            install_files(source, target)
            print("skill 已安装到 {}（{}）".format(target, source_version))
    else:
        print("skill 已位于安装目录 {}".format(target))

    if args.no_claude_code:
        print("已跳过 Claude Code 链接")
    else:
        link = os.path.abspath(os.path.expanduser(args.claude_skill_dir or DEFAULT_CLAUDE_DIR))
        link_claude_code(link, target, args.force)
    print_agent_pointers(target)


# --------------------------------------------------------------------------- 子命令

def parse_levels(text):
    if not text:
        return []
    return [item for item in text.split(",") if item != ""]


def cmd_envs(_args):
    return call(LEVELS_PATH, {"levels": [], "refreshCache": False})


def cmd_ds(args):
    if args.env:
        return call(LEVELS_PATH, {"levels": [str(args.env)], "refreshCache": False})
    return call(DS_PATH, {})


def cmd_ls(args):
    return call(LEVELS_PATH, {"levels": parse_levels(args.levels),
                              "refreshCache": args.refresh})


def cmd_leaf(args):
    return call(LEAF_PATH, {"levels": parse_levels(args.levels),
                            "leafType": args.type,
                            "refreshCache": args.refresh})


def cmd_owners(_args):
    return call(OWNERS_PATH, {})


def cmd_pairs(args):
    payload = {"projectGroupId": args.group}
    if args.project:
        payload["projectId"] = args.project
    if args.side:
        payload["side"] = args.side
    return call(PAIRS_PATH, payload)


def read_sql(args):
    if args.file:
        with open(args.file, "r", encoding="utf-8") as handle:
            return handle.read()
    if args.sql:
        return args.sql
    raise DbmsError("需要 --sql 或 --file")


def cmd_sql(args):
    return call(QUERY_PATH, {
        "levels": parse_levels(args.levels),
        "queryType": args.plan and "RequestPlan" or "RequestQuery",
        "queryString": read_sql(args),
        "queryForce": bool(args.force),
    }, timeout=120)


def cmd_tickets(args):
    payload = {"dbName": args.db, "executedOnly": bool(args.executed),
               "page": args.page, "size": args.size}
    if args.type:
        payload["ticketType"] = args.type
    return call(TICKETS_PATH, payload)


def cmd_ticket_detail(args):
    return call(TICKET_DETAIL_PATH, {"ticketId": args.id})


def cmd_ticket_statements(args):
    return call(TICKET_STMT_PATH, {"ticketId": args.id})


def load_body(args):
    if args.body:
        with open(args.body, "r", encoding="utf-8") as handle:
            return json.load(handle)
    if args.json:
        return json.loads(args.json)
    raise DbmsError("需要 --body <file> 或 --json '<payload>'")


def cmd_ticket_submit(args):
    payload = load_body(args)
    missing = [k for k in ("ticketType", "ticketTitle", "projectGroupId", "groups")
               if payload.get(k) in (None, "", [])]
    if missing:
        raise DbmsError("提交前缺少必填字段: {}".format(", ".join(missing)))
    if payload["ticketType"] not in ("PRE_DDL", "PROD_DML"):
        raise DbmsError("ticketType 只能是 PRE_DDL 或 PROD_DML")
    if payload["ticketType"] == "PROD_DML" and not payload.get("description"):
        raise DbmsError("PROD_DML 必须填写变更说明 description")
    if payload["ticketType"] == "PRE_DDL" and payload.get("approvalMode") == "VIA_RELEASE":
        raise DbmsError("PRE_DDL 只允许 approvalMode=DIRECT")
    for group in payload["groups"]:
        if "pairId" not in group or not group.get("sqlContent"):
            raise DbmsError("groups[] 每项必须包含 pairId 与 sqlContent")
    return call(TICKET_SUBMIT_PATH, payload)


def cmd_raw(args):
    return call(args.path, json.loads(args.body) if args.body else {})


# --------------------------------------------------------------------------- 输出

def print_sql_result(data):
    if not data:
        print("(无 data)")
        return
    print("ruleCheckLevel: {}".format(data.get("ruleCheckLevel")))
    for msg in data.get("msgList") or []:
        print("  [{}] {}".format(msg.get("level", "-"), msg.get("message", "")))
        for entity in msg.get("entities") or []:
            if entity.get("level") == "Error":
                print("    -> {}".format(entity.get("message")))
    for tag in data.get("rewriteTags") or []:
        print("rewriteTag: {}".format(tag))

    columns = data.get("columnList") or []
    rows = data.get("rows") or []
    if columns:
        print("\n{} 行".format(data.get("fetchCount", len(rows))))
        print(" | ".join(str(c) for c in columns))
        for row in rows[:200]:
            # 接口返回 rows[].data[].value；mask=true 表示脱敏占位，原样展示
            cells = (row.get("data") or []) if isinstance(row, dict) else row
            print(" | ".join(str((cell or {}).get("value")) for cell in cells))
        if len(rows) > 200:
            print("... 已省略 {} 行,用 --json 输出完整结果".format(len(rows) - 200))


def main():
    parser = argparse.ArgumentParser(
        prog="dbms.py",
        description="DBMS OpenAPI 客户端。凭据从 DBMS_AK / DBMS_SK 环境变量读取。")
    parser.add_argument("--json", dest="raw_json", action="store_true",
                        help="输出完整 JSON(不加则做可读化处理)")
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("envs", help="列出环境 ID")
    p.set_defaults(func=cmd_envs)

    p = sub.add_parser("ds", help="列出数据源(指定 --env 时按环境浏览)")
    p.add_argument("--env", help="环境数字 ID")
    p.set_defaults(func=cmd_ds)

    p = sub.add_parser("ls", help="按 levels 逐级浏览")
    p.add_argument("--levels", default="", help="逗号分隔,如 1,23")
    p.add_argument("--refresh", action="store_true")
    p.set_defaults(func=cmd_ls)

    p = sub.add_parser("leaf", help="列出叶对象(表/视图等)")
    p.add_argument("--levels", required=True)
    p.add_argument("--type", default="Table")
    p.add_argument("--refresh", action="store_true")
    p.set_defaults(func=cmd_leaf)

    p = sub.add_parser("sql", help="同步执行查询或 DML")
    p.add_argument("--levels", required=True)
    p.add_argument("--sql")
    p.add_argument("--file", help="从文件读取 SQL(推荐,避免转义问题)")
    p.add_argument("--force", action="store_true", help="规则告警后强制执行,默认关闭")
    p.add_argument("--plan", action="store_true", help="取执行计划")
    p.set_defaults(func=cmd_sql)

    p = sub.add_parser("owners", help="项目 / 项目组字典")
    p.set_defaults(func=cmd_owners)

    p = sub.add_parser("pairs", help="按项目组查库映射, 返回 pairId")
    p.add_argument("--group", type=int, required=True, help="projectGroupId")
    p.add_argument("--project", type=int, help="projectId, 可省略")
    p.add_argument("--side", choices=["PRE", "PROD"], help="只看某一侧, 默认两侧")
    p.set_defaults(func=cmd_pairs)

    p = sub.add_parser("tickets", help="按库名查工单列表")
    p.add_argument("--db", required=True)
    p.add_argument("--type", choices=["PRE_DDL", "PROD_DML"])
    p.add_argument("--executed", action="store_true")
    p.add_argument("--page", type=int, default=1)
    p.add_argument("--size", type=int, default=20)
    p.set_defaults(func=cmd_tickets)

    p = sub.add_parser("ticket-detail", help="工单详情")
    p.add_argument("--id", type=int, required=True)
    p.set_defaults(func=cmd_ticket_detail)

    p = sub.add_parser("ticket-statements", help="工单语句组与预检结果")
    p.add_argument("--id", type=int, required=True)
    p.set_defaults(func=cmd_ticket_statements)

    p = sub.add_parser("ticket-submit", help="提交工单")
    p.add_argument("--body", help="payload JSON 文件")
    p.add_argument("--json", dest="json", help="payload JSON 字符串")
    p.set_defaults(func=cmd_ticket_submit)

    p = sub.add_parser("raw", help="直接调用任意 /api/open 路径")
    p.add_argument("--path", required=True)
    p.add_argument("--body", help="JSON 字符串,默认 {}")
    p.set_defaults(func=cmd_raw)

    p = sub.add_parser("version", help="显示本地 skill 版本")
    p.set_defaults(func=cmd_version)

    p = sub.add_parser("check-update", help="检查服务端是否有新的 skill 版本")
    p.set_defaults(func=cmd_check_update)

    p = sub.add_parser("self-update", help="下载并替换为服务端最新 skill")
    p.set_defaults(func=cmd_self_update)

    p = sub.add_parser("install", help="安装/迁移到统一目录，并创建 Claude Code 链接")
    p.add_argument("--target", help="skill 安装目录，默认 ~/.dbms-skills/dbms-ai-sql")
    p.add_argument("--claude-skill-dir", help="Claude Code skill 链接路径，默认 ~/.claude/skills/dbms-ai-sql")
    p.add_argument("--no-claude-code", action="store_true", help="不创建 Claude Code 链接")
    p.add_argument("--force", action="store_true", help="替换已有链接或目录（目录会先备份）")
    p.set_defaults(func=cmd_install)

    args = parser.parse_args()
    try:
        data = args.func(args)
    except DbmsError as e:
        print("错误: {}".format(e), file=sys.stderr)
        return 1

    if args.command in ("version", "check-update", "self-update", "install"):
        return 0
    if args.command == "sql" and not args.raw_json:
        print_sql_result(data)
    else:
        print(json.dumps(data, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
