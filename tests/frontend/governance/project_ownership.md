# Project ownership

## Purpose
Verify project/group selection, ledger filtering/correction and same-group releases without altering executed SQL facts.

## Scope
`/manager/projectOwnership`, management DB mappings, governance SQL create, `/ticket`, ticket detail, `/dbChange/ledger`, release detail; console ownership APIs and Open API dictionary/filters. Real DingTalk fields need template integration. No SQL-engine changes.

## Preconditions
Local/test frontend :8080 and backend :8222; ownership migration applied. Use Chrome via `chrome:control-chrome`, tabs in `codex` group, reuse signed-in sessions without reading credentials. Accounts: primary/maintainer, ticket owner, other ordinary user, other-tenant admin. Controlled PRE/PROD test database pair only. Never run destructive fixtures on production.

## Test Data
Use a unique suffix for project/group codes and names (max 64/128 characters). Two distinct groups under one project and a same-name group under another. Create non-destructive SQL against an isolated test table; PRE ticket must finish successfully, PROD_DML VIA_RELEASE must enter WAIT_RELEASE. Retain one historical unassigned eligible ticket. Locate records by suffix rather than fixed IDs. Disable created dictionaries at cleanup; retain required audit/SQL facts.

## Suites

All cases start signed in, loaded route, no pending requests. Restore any changed filter/modal after each case.

- OWN-S01 Smoke, P1: open management as admin; verify concrete page title, highlighted nav, two seeded projects and group creation entry. Ordinary user cannot see/manage this page but can load selectors. Cleanup: return to ledger.
- OWN-M01 Main Flow, P1: create enabled group under a main project; open SQL create, select project/group, change parent and observe cleared group; submit a test PRE and PROD_DML ticket separately. Detail and list show selected snapshots. Cleanup: retain fixtures for remaining cases.
- OWN-B01 Boundaries, P1: empty/whitespace code/name blocks save; exact 64/128 lengths accepted, exceeding values blocked; Unicode preserved; duplicate sibling name/code fails without changing existing row. Disabled parent/group absent from new selectors but present in historical filters. Cleanup: disable added fixtures.
- OWN-M02 Filters/State Consistency, P1: ledger starts unfiltered. Select parent then group and compare visible IDs to Open API filtered query on the same tenant; toggle unassigned and observe specific selections clear. Combine type/merge filters. Rapidly switch ownership filters under throttling; final rows match last selection and selected rows clear. Cleanup: clear filters.
- OWN-P01 Permission, P1: own unmerged ledger permits correction; other user must not mutate it; same-tenant admin can correct. Cross-tenant admin cannot correct despite legacy read visibility. Refresh confirms state. Cleanup: restore original ownership via authorized account.
- OWN-C01 Repeat And Concurrency, P1: two tabs load same ticket ownership; first saves a new group, second submits old current group and receives refresh/conflict error. Also race release merge against correction: final release/source ownership must be serially consistent. Inspect audit actor/before/after through authorized database read. Cleanup: return release through existing state guard before unlink/correction.
- OWN-M03 Main Flow, P1: select tickets of distinct group IDs (including identical names) and attempt merge; creation fails. Unassigned ticket also fails. Assign same group then merge, verify release detail snapshot. Rename dictionary; retry outbound remains old snapshot. Cleanup: return nonexecuting release, then restore fixture names.
- OWN-M04 Lifecycle, P1: returned release frees associations; source correction succeeds without SQL or results changing; resubmit using final same-group tickets freezes new names. Browser refresh/back/reopen displays persisted facts. Cleanup: follow existing release cancellation path.
- OWN-F01 Failure And Recovery, P2: network offline/401/403/500 while loading/saving; shared error handling shows failure, save loading clears, retry reloads authoritative rows without optimistic mutation. Double-click save produces no duplicate dictionary records. Cleanup: restore network/session.
- OWN-E01 Extreme, P2: no groups configured shows empty options; single group works; narrow 375px and wide 1440px layouts, 200% zoom show wrapped controls and horizontal tables without hidden actions. Large dictionaries use filterable selectors; create bulk data only with an approved isolated fixture script (otherwise skip that subcase). Cleanup: reset zoom/viewport and disable fixtures.
- OWN-I01 Integration, P1: real test DingTalk template includes exact DDSelectField names and options. Create release through autoOps and verify both values displayed; retry does not create a second flow. External-first flow uses dictionary IDs to filter and creates same-group release with skipOutbound. Cleanup: cancel test approvals through approved flow.

### Mapping ownership cases

Prepare enabled projects A/B, groups A1/A2/B1, project-shared mapping AS, group mappings A1M/A2M/B1M, one unassigned legacy mapping and one PROD-only mapping. Use isolated databases. Each case starts with loaded management mappings or SQL-create route and no pending requests.

- OWN-DB01 Management, P1: open mapping management as administrator; service tab and service selector are absent. Create with A only, refresh and verify “main project shared”; edit to A1 then clear group, save and reopen to verify null group persists. Empty parent blocks save. Legacy mapping remains visible with unassigned label. Search by project/group name finds assigned mappings. Cleanup: restore fixture assignments.
- OWN-DB02 Filtering, P1: in new SQL ticket choose A; AS/A1M/A2M appear, B1M/unassigned do not. Choose A1; only AS/A1M appear. Choose PRE then PROD; PROD-only mapping appears only for PROD. Choose A2 after selecting A1M; A1M and its editor are removed with a warning; shared mapping SQL remains. Clear parent and observe empty selection. Cleanup: leave without submitting.
- OWN-DB03 Failure and ordering, P1: throttle network and rapidly switch A/B; last project determines final choices. Simulate failed candidate request; old SQL editors remain, submit is blocked, retry reloads choices. Test unmount before response then return. Workbench redirect draft is retained until matching ownership is selected. Cleanup: restore network and discard draft.
- OWN-DB04 Admission, P1: use an authorized test client to submit another project's pair, another group's pair, disabled ownership and unassigned pair; all fail before ticket creation. Shared pair succeeds for either A group. Disable A2 then parent-only query no longer offers A2M. Tenant A cannot see tenant B target mappings. Cleanup: restore dictionaries and cancel nonexecuting test tickets.

## Cleanup
Return/unlink only nonexecuting test releases, restore corrected labels when appropriate, disable new dictionaries; preserve source execution facts and audit. Revert network/viewport/account changes. Do not delete historical SQL or audit records.

## Skip Conditions
Missing `chrome:control-chrome` or missing signed-in role prevents browser execution; use compile/unit/static checks as partial evidence and report the UI gap. Missing test databases/bridge/template prevents SQL and DingTalk end-to-end cases; report separately. DB concurrency and transaction rollback require real MySQL; unit mocks cannot establish them. No unsafe substitute browser or production mutation.
