# Skills

This directory contains project-specific skills for maintaining open-cdm.

## Available Skills

| Skill | Purpose |
| --- | --- |
| [`open-cdm-change-version`](open-cdm-change-version/SKILL.md) | Prepare an open-cdm release from an exact Git range, generate bilingual release notes, attribute community contributors, and update current version references. |
| [`dbms-ai-sql`](dbms-ai-sql/SKILL.md) | Let AI read real table structures and data through the DBMS OpenAPI, generate executable MySQL/PostgreSQL change SQL, and run it or submit a `PRE_DDL` / `PROD_DML` ticket per environment permissions. |

## Usage

Invoke a skill with an explicit target version:

```text
$open-cdm-change-version 4.1.2
```

The skill keeps commit, tag, branch, and push operations outside the release-preparation workflow unless the user explicitly requests them.

Invoke the SQL skill with the business change you need:

```text
$dbms-ai-sql 给订单表加一个下单渠道字段，并回填存量数据
```

`dbms-ai-sql` is a multi-file package: `SKILL.md` carries the SQL rules, the environment matrix, the OpenAPI reference, the ticket fields and the project-ownership / database-mapping dictionary, while `dbms.py` is the signed client the document calls. Distribute the whole `dbms-ai-sql/` directory; `SKILL.md` alone cannot execute the API flows. Administrators keep the dictionary in §8 of `SKILL.md` up to date, and [`dbms-ai-sql/INSTALL.md`](dbms-ai-sql/INSTALL.md) explains how to install the package for Claude Code and other agents.

The console hosts the package itself at `/api/skill/*` (`version`, `bundle`, `files/{name}`), so developers do not depend on an external marketplace. Installed clients check and update with `python3 dbms.py check-update` / `python3 dbms.py self-update`; bump `dbms-ai-sql/VERSION` and the `version:` field in `SKILL.md` whenever the package changes.

Skill-only changes do not require a backend rebuild: the console prefers `skills/dbms-ai-sql/` next to the running backend (or the directory named by `-Dclouddm.skill.dir`) over the classpath copy and reloads it when the four files change. Bump `VERSION` and the `SKILL.md` `version:` field, sync the whole directory, and installed clients can `self-update` immediately.

## Structure

Each skill keeps its entry instructions in `SKILL.md`. Optional `agents/`, `references/`, and `scripts/` directories provide UI metadata, focused guidance, and deterministic helpers used by that skill.

When updating a skill, keep links relative to its directory, avoid generated output and credentials, and validate any changed helper scripts before submitting the change.
