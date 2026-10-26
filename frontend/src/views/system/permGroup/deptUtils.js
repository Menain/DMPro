// 钉钉部门绑定的展示/提交口径（与后端 PermGroupServiceImpl.replaceDeptBindings、
// PermGroupVO.dingDepts 契约一致）：字典名称缺失时一律裸显部门 ID（手填 ID 兼容）。

// tags 下拉提交前的规整：trim、去空、去重
export function normalizeDeptIds(values) {
  const result = [];
  (values || []).forEach((value) => {
    const deptId = String(value ?? '').trim();
    if (deptId && !result.includes(deptId)) {
      result.push(deptId);
    }
  });
  return result;
}

// 字典下拉 options：有名称显示「名称 (ID)」，否则裸显 ID
export function buildDeptOptions(dictList) {
  return (dictList || []).map((dept) => ({
    value: dept.deptId,
    label: dept.deptName ? `${dept.deptName} (${dept.deptId})` : dept.deptId
  }));
}

// 详情页只读回显：「名称 (ID)」逗号连接，空绑定显示 '-'
export function formatDeptBindings(depts) {
  if (!depts || !depts.length) {
    return '-';
  }
  return depts.map((dept) => (dept.deptName ? `${dept.deptName} (${dept.deptId})` : dept.deptId)).join(', ');
}
