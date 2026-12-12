<!--
  Resource permission tab for permission group detail.
  Tree lazy-loading and node structure adapted from views/system/subaccount/auth/authDm.vue:
  - @wsfe/vue-tree with Instance → CATALOG → SCHEMA → TABLE hierarchy
  - dmAuthListElementsOfLevel (non-leaf) / dmAuthListElementOfLeaf (leaf) services
  - levels array + parent chain for resPath construction
  Selection output maps to PermGroupResourceFO (groupId, authKind, resId, resPaths, authLabels, startTime, endTime).
-->
<template>
  <div class="perm-group-resource-tab">
    <div class="grant-section">
      <div class="grant-section__tree">
        <a-spin v-if="treeLoading" size="small" />
        <v-tree
          ref="resourceTree"
          keyField="key"
          checkable
          :cascade="false"
          :emptyText="$t('zan-wu-shu-ju')"
          :render="renderNode"
          :expandedKeys="expandedKeys"
          @expand="handleNodeExpand"
          @checked-change="handleCheckedChange"
          @click="handleNodeFocus"
        />
      </div>
      <div class="grant-section__labels">
        <div class="grant-section__panel-title">{{ $t('cao-zuo-quan-xian') }}</div>
        <AuthLabelTreePanel :node="focusNode" v-model="currentLabelSelection" />
      </div>
      <div class="grant-section__settings">
        <Form :label-width="100">
          <FormItem :label="$t('shou-quan-shi-jian')">
            <div class="time-range-presets">
              <button
                v-for="range in timeRanges"
                :key="range.key"
                type="button"
                class="time-preset-btn"
                :class="{ 'is-active': curRangeKey === range.key }"
                @click="handleRangeChange(range.key)"
              >
                {{ range.label }}
              </button>
            </div>
            <div v-if="showCustomTime" class="custom-time">
              <a-date-picker v-model:value="grantData.startTime" show-time format="YYYY-MM-DD HH:mm:ss" :placeholder="$t('kai-shi-shi-jian')" />
              <span class="time-separator">~</span>
              <a-date-picker v-model:value="grantData.endTime" show-time format="YYYY-MM-DD HH:mm:ss" :placeholder="$t('jie-shu-shi-jian')" />
            </div>
          </FormItem>
        </Form>
        <div class="grant-section__submit">
          <Button type="primary" :loading="grantLoading" :disabled="checkedNodes.length === 0" @click="handleGrant">
            {{ $t('shou-quan-zi-yuan') }}
          </Button>
          <span v-if="checkedNodes.length" class="checked-count">{{ $t('yi-xuan-ze-n-ge', [checkedNodes.length]) }}</span>
        </div>
      </div>
    </div>

    <div class="resource-toolbar">
      <span class="resource-toolbar__summary">
        {{ $t('shou-quan-gai-lan', [summary.dsCount, summary.libCount, summary.permCount]) }}
      </span>
      <div class="resource-toolbar__filters">
        <Input v-model="searchKeyword" class="resource-filter resource-filter--search" clearable :placeholder="$t('sou-suo-shu-ju-yuan-huo-ku')" />
        <Select v-model="filterLabel" class="resource-filter" clearable :placeholder="$t('quan-xian-biao-qian')">
          <Option v-for="label in allLabels" :key="label" :value="label">{{ label }}</Option>
        </Select>
        <Select v-model="filterEnv" class="resource-filter" clearable :placeholder="$t('huan-jing')">
          <Option v-for="env in envOptions" :key="env" :value="env">{{ env }}</Option>
        </Select>
      </div>
    </div>

    <div class="table-container">
      <Table
        :columns="resourceColumns"
        :data="displayRows"
        size="small"
        :loading="resourceLoading"
        :span-method="handleSpan"
        :row-class-name="groupRowClassName"
        :no-data-text="$t('zan-wu-shou-quan-zi-yuan')"
        border
      >
        <template #resources="{ row }">
          <div v-if="row.__group" class="ds-group-header" @click="toggleGroup(row.resId)">
            <span class="ds-group-header__arrow" :class="{ 'is-expanded': !collapsedGroups[row.resId] }"></span>
            <Tag v-if="row.envName" size="small" :color="envTagColor(row.envName)">{{ row.envName }}</Tag>
            <span class="ds-group-header__name">{{ row.dsName }}</span>
            <span v-if="row.dsType" class="ds-group-header__type">{{ row.dsType }}</span>
            <span class="ds-group-header__meta">
              {{ $t('shu-ju-yuan-shou-quan-gai-yao', [row.libraries.length, row.rows.length]) }}
            </span>
          </div>
          <div v-else class="lib-tags">
            <Tag v-for="lib in row.libraries.slice(0, 8)" :key="lib" size="small">{{ lib }}</Tag>
            <Tooltip v-if="row.libraries.length > 8" transfer :content="row.libraries.slice(8).join('、')" :max-width="420">
              <Tag size="small">{{ '+' + (row.libraries.length - 8) }}</Tag>
            </Tooltip>
          </div>
        </template>
        <template #authLabels="{ row }">
          <div class="auth-labels">
            <Tag v-for="label in row.authLabels" :key="label" size="small">{{ label }}</Tag>
            <span v-if="!row.authLabels || !row.authLabels.length" class="auth-labels__all">
              {{ $t('quan-bu-shu-ju-quan-xian') }}
            </span>
          </div>
        </template>
        <template #timeRange="{ row }">
          <span v-if="!row.startTime && !row.endTime">{{ $t('yong-jiu') }}</span>
          <span v-else>{{ formatDate(row.startTime) }} ~ {{ formatDate(row.endTime) }}</span>
        </template>
        <template #action="{ row }">
          <Poptip
            v-if="myAuth.includes('RDP_PERM_GROUP_MANAGE')"
            confirm
            transfer
            :cancel-text="$t('qu-xiao')"
            :ok-text="$t('que-ding')"
            :title="$t('que-ding-hui-shou-gai-zi-yuan-ma')"
            @on-ok="handleRevoke(row)"
          >
            <Button type="text" size="small">{{ $t('hui-shou-zi-yuan') }}</Button>
          </Poptip>
        </template>
      </Table>
    </div>
  </div>
</template>

<script>
import { h } from 'vue';
import { mapState } from 'vuex';
import VTree from '@wsfe/vue-tree';
import dayjs from 'dayjs';
import AuthLabelTreePanel from './AuthLabelTreePanel.vue';

const START_RECORD_NAMES_CONUT = 2;

const ELEMENT_TYPE_MAP = {
  Instance: 'INSTANCE',
  INSTANCE: 'INSTANCE',
  Catalog: 'CATALOG',
  CATALOG: 'CATALOG',
  EXTERNAL_CATALOG: 'CATALOG',
  Schema: 'SCHEMA',
  SCHEMA: 'SCHEMA',
  EXTERNAL_SCHEMA: 'SCHEMA',
  Table: 'TABLE',
  TABLE: 'TABLE'
};

const ELEMENT_REVERSE_TYPE_MAP = {
  INSTANCE: 'Instance',
  CATALOG: 'Catalog',
  SCHEMA: 'Schema',
  TABLE: 'Table'
};

export default {
  name: 'PermGroupResourceTab',
  components: { VTree, AuthLabelTreePanel },
  props: {
    groupId: { type: Number, required: true }
  },
  computed: {
    ...mapState(['myAuth']),
    currentLabelSelection: {
      get() {
        if (!this.focusNode) {
          return [];
        }
        return this.labelSelectionMap[this.focusNode.key] || [];
      },
      set(val) {
        if (this.focusNode) {
          this.labelSelectionMap[this.focusNode.key] = val;
        }
      }
    },
    resourceColumns() {
      return [
        { title: this.$t('zi-yuan-fan-wei'), slot: 'resources', minWidth: 320 },
        { title: this.$t('quan-xian-biao-qian'), slot: 'authLabels', minWidth: 200 },
        { title: this.$t('shou-quan-shi-jian'), slot: 'timeRange', width: 190 },
        { title: this.$t('chuang-jian-shi-jian'), key: 'gmtCreate', width: 170 },
        { title: this.$t('cao-zuo'), slot: 'action', width: 110 }
      ];
    },
    allLabels() {
      const labels = new Set();
      this.resourceList.forEach((row) => {
        (row.authLabels || []).forEach((label) => labels.add(label));
      });
      return [...labels].sort();
    },
    envOptions() {
      const envs = new Set();
      this.resourceList.forEach((row) => {
        const ds = this.dsMap[row.resId];
        if (ds && ds.envName) {
          envs.add(ds.envName);
        }
      });
      return [...envs].sort();
    },
    // 原始授权是「一条路径一行」，这里按数据源分组，再按「权限标签 + 时间范围」合并库名。
    resourceGroups() {
      const groups = new Map();
      this.resourceList.forEach((row) => {
        const ds = this.dsMap[row.resId] || {};
        if (!groups.has(row.resId)) {
          groups.set(row.resId, {
            resId: row.resId,
            dsName: ds.name || `#${row.resId}`,
            envName: ds.envName || '',
            dsType: ds.type || '',
            rows: new Map()
          });
        }
        const group = groups.get(row.resId);
        const labels = [...(row.authLabels || [])].sort();
        const permKey = JSON.stringify([row.authKind, labels, row.startTime || '', row.endTime || '']);
        if (!group.rows.has(permKey)) {
          group.rows.set(permKey, {
            key: `${row.resId}-${permKey}`,
            authKind: row.authKind,
            authLabels: labels,
            startTime: row.startTime,
            endTime: row.endTime,
            gmtCreate: row.gmtCreate,
            libraries: new Set(),
            ids: []
          });
        }
        const perm = group.rows.get(permKey);
        perm.libraries.add(this.displayLibrary(row.resPath));
        perm.ids.push(row.id);
        if (row.gmtCreate && (!perm.gmtCreate || row.gmtCreate < perm.gmtCreate)) {
          perm.gmtCreate = row.gmtCreate;
        }
      });
      return [...groups.values()]
        .map((group) => {
          const rows = [...group.rows.values()]
            .map((row) => ({ ...row, libraries: this.sortLibraries([...row.libraries]) }))
            .sort((a, b) => b.libraries.length - a.libraries.length);
          const libraries = this.sortLibraries([...new Set(rows.flatMap((row) => row.libraries))]);
          return { ...group, rows, libraries };
        })
        .sort((a, b) => this.envRank(a.envName) - this.envRank(b.envName) || a.dsName.localeCompare(b.dsName));
    },
    visibleGroups() {
      const keyword = this.searchKeyword.trim().toLowerCase();
      return this.resourceGroups
        .map((group) => {
          const rows = this.filterLabel ? group.rows.filter((row) => row.authLabels.includes(this.filterLabel)) : group.rows;
          const libraries = this.sortLibraries([...new Set(rows.flatMap((row) => row.libraries))]);
          return { ...group, rows, libraries };
        })
        .filter((group) => {
          if (this.filterEnv && group.envName !== this.filterEnv) {
            return false;
          }
          if (!group.rows.length) {
            return false;
          }
          if (!keyword) {
            return true;
          }
          const dsHit = group.dsName.toLowerCase().includes(keyword) || group.envName.toLowerCase().includes(keyword);
          return dsHit || group.libraries.some((lib) => lib.toLowerCase().includes(keyword));
        });
    },
    summary() {
      const libraries = new Set();
      let permCount = 0;
      this.visibleGroups.forEach((group) => {
        group.rows.forEach((row) => {
          permCount += 1;
          row.libraries.forEach((lib) => libraries.add(`${group.resId}::${lib}`));
        });
      });
      return { dsCount: this.visibleGroups.length, libCount: libraries.size, permCount };
    },
    displayRows() {
      const rows = [];
      this.visibleGroups.forEach((group) => {
        rows.push({ ...group, __group: true });
        if (!this.collapsedGroups[group.resId]) {
          group.rows.forEach((row) => rows.push({ ...row, __group: false }));
        }
      });
      return rows;
    },
    timeRanges() {
      return [
        { key: 'permanent', label: this.$t('yong-jiu') },
        { key: '1d', label: this.$t('yi-tian') },
        { key: '1w', label: this.$t('yi-zhou') },
        { key: '1m', label: this.$t('yi-ge-yue') },
        { key: '1y', label: this.$t('yi-nian') },
        { key: 'custom', label: this.$t('zi-ding-yi') }
      ];
    },
    showCustomTime() {
      return this.curRangeKey === 'custom';
    }
  },
  data() {
    return {
      resourceLoading: false,
      resourceList: [],
      dsMap: {},
      searchKeyword: '',
      filterLabel: '',
      filterEnv: '',
      collapsedGroups: {},
      treeLoading: false,
      originTree: [],
      expandedKeys: [],
      checkedNodes: [],
      focusNode: null,
      labelSelectionMap: {},
      grantLoading: false,
      curRangeKey: 'permanent',
      grantData: {
        startTime: null,
        endTime: null
      }
    };
  },
  watch: {
    groupId() {
      this.getResourceList();
      this.loadDsList();
      this.loadTree();
    }
  },
  methods: {
    formatDate(date) {
      if (!date) return '-';
      return dayjs(date).format('YYYY-MM-DD HH:mm:ss');
    },
    // 资源路径形如 /库/ 或 /库/schema/表/，列表按「库」维度展示，只取第一段。
    displayLibrary(resPath) {
      if (!resPath || resPath === '/') {
        return this.$t('quan-bu-ku');
      }
      const segments = resPath.split('/').filter(Boolean);
      return segments[0] || this.$t('quan-bu-ku');
    },
    sortLibraries(libraries) {
      const allLabel = this.$t('quan-bu-ku');
      return libraries.sort((a, b) => {
        if (a === allLabel) return -1;
        if (b === allLabel) return 1;
        return a.localeCompare(b);
      });
    },
    envRank(envName) {
      const ranks = [
        ['生产', 0],
        ['预发', 1],
        ['测试', 2],
        ['开发', 3]
      ];
      const hit = ranks.find(([key]) => envName.includes(key));
      return hit ? hit[1] : 9;
    },
    envTagColor(envName) {
      const colors = {
        生产: 'red',
        预发: 'orange',
        测试: 'blue',
        开发: 'green'
      };
      const key = Object.keys(colors).find((name) => envName.includes(name));
      return key ? colors[key] : 'default';
    },
    toggleGroup(resId) {
      this.collapsedGroups = { ...this.collapsedGroups, [resId]: !this.collapsedGroups[resId] };
    },
    handleSpan({ row, columnIndex }) {
      if (row.__group) {
        if (columnIndex === 0) {
          return { rowspan: 1, colspan: this.resourceColumns.length };
        }
        return { rowspan: 0, colspan: 0 };
      }
      return { rowspan: 1, colspan: 1 };
    },
    groupRowClassName(row) {
      return row.__group ? 'perm-group-ds-row' : '';
    },
    genUniqueId() {
      return `${Date.now()}-${Math.floor(Math.random() * 100000000)}`;
    },
    isLeafNode(node) {
      return node?.levels?.length > START_RECORD_NAMES_CONUT && node?.objType !== 'CATALOG' && node?.objType !== 'EXTERNAL_CATALOG';
    },
    getParentObjIds(currentNode) {
      const parentObjIds = [];
      let current = currentNode;
      while (current && current.parent) {
        parentObjIds.push(current.parent.objId);
        current = current.parent;
      }
      return parentObjIds.reverse();
    },
    getResPathByIdAndName(node) {
      if (!node) return [];
      let resPath = node?.levels;
      if (node?.levels?.length > START_RECORD_NAMES_CONUT) {
        resPath = node.levels.slice(0, 2).concat(node.objName);
        const parentNames = [];
        let curNode = node.parent;
        while (curNode && curNode.levels?.length > START_RECORD_NAMES_CONUT) {
          parentNames.push(curNode.objName);
          curNode = curNode.parent;
        }
        resPath = resPath.concat(parentNames);
      }
      if (resPath.length === 4) {
        [resPath[2], resPath[3]] = [resPath[3], resPath[2]];
      }
      return resPath;
    },
    getLeafType(node) {
      const nodeType = ELEMENT_TYPE_MAP[node?.objType] || node?.objType;
      if (nodeType === 'SCHEMA') {
        return ELEMENT_REVERSE_TYPE_MAP.TABLE || 'Table';
      }
      if (nodeType === 'CATALOG') {
        return ELEMENT_REVERSE_TYPE_MAP.SCHEMA || 'Schema';
      }
      return '';
    },
    renderNode(node) {
      return h('span', { class: 'tree-node-label' }, node.objName || '');
    },
    findInstanceAncestor(node) {
      let current = node;
      while (current) {
        if (current.objType === 'Instance' || current.objType === 'INSTANCE') {
          return current;
        }
        current = current.parent;
      }
      return null;
    },
    buildResPathString(node) {
      const instance = this.findInstanceAncestor(node);
      if (!instance) {
        return '';
      }
      if (node === instance) {
        return '';
      }
      const names = [];
      let current = node;
      while (current && current !== instance) {
        names.unshift(current.objName);
        current = current.parent;
      }
      return names.join('/');
    },
    findRawNodeByKey(nodes, key) {
      for (const item of nodes || []) {
        if (item.key === key) {
          return item;
        }
        const found = this.findRawNodeByKey(item.children, key);
        if (found) {
          return found;
        }
      }
      return null;
    },
    handleNodeExpand(node) {
      if (!node) {
        return;
      }
      const idx = this.expandedKeys.indexOf(node.key);
      // 折叠时必须同步移除：树组件每次 setData 都会按 expandedKeys 重新展开，
      // 遗留的历史 key 会在下一次懒加载刷新时把已折叠的兄弟节点一起展开。
      if (!node.expand) {
        if (idx !== -1) {
          this.expandedKeys.splice(idx, 1);
        }
        return;
      }
      if (idx === -1) {
        this.expandedKeys.push(node.key);
      }
      const raw = this.findRawNodeByKey(this.originTree, node.key) || node;
      if (raw.loaded || this.isResourceLeaf(raw)) {
        return;
      }
      this.loadChildren(raw);
    },
    isResourceLeaf(node) {
      return !!node?.isLeaf || ELEMENT_TYPE_MAP[node?.objType] === 'TABLE';
    },
    async loadTree() {
      this.treeLoading = true;
      try {
        const res = await this.$services.dmAuthListElementsOfLevel({
          data: { authKind: 'DataSource', resPaths: [] }
        });
        if (res.success && Array.isArray(res.data)) {
          this.originTree = res.data.map((item) => {
            item.children = [{}];
            item.loaded = false;
            item.levels = [item.objId];
            item.key = this.genUniqueId();
            item.parent = null;
            item.levels = [item.objId];
            item.isLeaf = ELEMENT_TYPE_MAP[item.objType] === 'TABLE';
            return item;
          });
          this.$refs.resourceTree?.setData(this.originTree);
        }
      } finally {
        this.treeLoading = false;
      }
    },
    async loadChildren(node) {
      const resPaths = this.getResPathByIdAndName(node);
      let res = { data: [] };
      if (this.isLeafNode(node)) {
        const leafType = this.getLeafType(node);
        if (!leafType) {
          node.loaded = true;
          delete node.children;
          return;
        }
        res = await this.$services.dmAuthListElementOfLeaf({
          data: { levels: resPaths, leafType }
        });
      } else {
        res = await this.$services.dmAuthListElementsOfLevel({
          data: { authKind: 'DataSource', resPaths }
        });
      }
      if (!res.success || !res.data?.length) {
        node.loaded = true;
        delete node.children;
        node.isLeaf = true;
        this.refreshTree();
        return;
      }
      const children = res.data.map((item) => {
        item.children = [{}];
        item.loaded = false;
        item.key = this.genUniqueId();
        item.parent = node;
        const parentObjIds = this.getParentObjIds(item);
        item.levels = [...parentObjIds, item.objId];
        item.isLeaf = ELEMENT_TYPE_MAP[item.objType] === 'TABLE';
        return item;
      });
      node.children = children;
      node.loaded = true;
      this.refreshTree();
    },
    refreshTree() {
      this.$refs.resourceTree?.setData(this.originTree);
    },
    initLabelSelection(node) {
      if (!node || node.key in this.labelSelectionMap) {
        return;
      }
      const instance = this.findInstanceAncestor(node);
      if (!instance) {
        this.labelSelectionMap[node.key] = [];
        return;
      }
      const path = this.buildResPathString(node);
      let expectedResPath;
      if (path) {
        expectedResPath = `/${path}/`;
      } else {
        expectedResPath = '/';
      }
      const row = this.resourceList.find((r) => Number(r.resId) === Number(instance.objId) && r.resPath === expectedResPath);
      if (row && row.authLabels) {
        this.labelSelectionMap[node.key] = [...row.authLabels];
      } else {
        this.labelSelectionMap[node.key] = [];
      }
    },
    handleCheckedChange(checkedNodes) {
      const newNodes = checkedNodes || [];
      const newKeys = new Set(newNodes.map((n) => n.key));
      const oldKeys = new Set(this.checkedNodes.map((n) => n.key));
      const addedNodes = newNodes.filter((n) => !oldKeys.has(n.key));
      const removedKeys = this.checkedNodes.filter((n) => !newKeys.has(n.key)).map((n) => n.key);
      // 取消勾选 = 节点退出本次提交集合：丢弃其待提交标签选择（再次勾选时由 initLabelSelection 从服务端回显）
      removedKeys.forEach((key) => {
        delete this.labelSelectionMap[key];
      });
      // 焦点在被取消节点中时转移到最后一个仍勾选的节点；无剩余勾选则回空态占位
      if (this.focusNode && removedKeys.includes(this.focusNode.key)) {
        if (newNodes.length > 0) {
          this.focusNode = newNodes[newNodes.length - 1];
        } else {
          this.focusNode = null;
        }
      }
      // 新增勾选：回显既有授权并将焦点设为最后新增节点（既有行为不变）
      addedNodes.forEach((node) => this.initLabelSelection(node));
      if (addedNodes.length > 0) {
        this.focusNode = addedNodes[addedNodes.length - 1];
      }
      this.checkedNodes = newNodes;
    },
    handleNodeFocus(node) {
      if (!node) {
        return;
      }
      this.focusNode = node;
      this.initLabelSelection(node);
    },
    handleRangeChange(key) {
      this.curRangeKey = key;
      if (key === 'permanent') {
        this.grantData.startTime = null;
        this.grantData.endTime = null;
      } else if (key !== 'custom') {
        const now = dayjs();
        this.grantData.startTime = now.toDate();
        const durationMap = { '1d': 1, '1w': 7, '1m': 30, '1y': 365 };
        this.grantData.endTime = now.add(durationMap[key], 'day').toDate();
      }
    },
    async handleGrant() {
      if (this.checkedNodes.length === 0) {
        this.$Message.warning(this.$t('qing-gou-xuan-zi-yuan'));
        return;
      }
      // 方案a：未选操作权限的勾选节点不会提交，warning 提示后剔除。
      const noLabelNodes = this.checkedNodes.filter((node) => {
        const labels = this.labelSelectionMap[node.key] || [];
        return labels.length === 0;
      });
      const grantableNodes = this.checkedNodes.filter((node) => {
        const labels = this.labelSelectionMap[node.key] || [];
        return labels.length > 0;
      });
      if (noLabelNodes.length > 0) {
        this.$Message.warning(this.$t('wei-xuan-cao-zuo-quan-xian-de-jie-dian-bu-ti-jiao'));
      }
      if (grantableNodes.length === 0) {
        return;
      }
      // 后端契约：resPaths 为单条路径的段列表，buildResourcePath 会将其 join 成单一路径。
      // 因此每个勾选节点必须独立提交一次，禁止把多节点路径塞进同一次请求的 resPaths。
      const payloads = [];
      grantableNodes.forEach((node) => {
        const instance = this.findInstanceAncestor(node);
        if (!instance) {
          return;
        }
        payloads.push({
          groupId: this.groupId,
          authKind: 'DataSource',
          resId: Number(instance.objId),
          resPaths: [this.buildResPathString(node)],
          authLabels: this.labelSelectionMap[node.key] || []
        });
      });
      if (payloads.length === 0) {
        this.$Message.warning(this.$t('qing-gou-xuan-zi-yuan'));
        return;
      }
      const timePayload = {};
      if (this.grantData.startTime) {
        timePayload.startTime = dayjs(this.grantData.startTime).format('YYYY-MM-DD HH:mm:ss');
      }
      if (this.grantData.endTime) {
        timePayload.endTime = dayjs(this.grantData.endTime).format('YYYY-MM-DD HH:mm:ss');
      }
      this.grantLoading = true;
      let failCount = 0;
      try {
        for (const payload of payloads) {
          const res = await this.$services.permGroupResourceGrant({
            data: { ...payload, ...timePayload },
            modal: false
          });
          if (!res.success) {
            failCount++;
          }
        }
      } finally {
        this.grantLoading = false;
      }
      if (failCount === 0) {
        this.$Message.success(this.$t('shou-quan-cheng-gong'));
        this.checkedNodes = [];
        this.$refs.resourceTree?.setData(this.originTree);
        await this.getResourceList();
      } else {
        this.$Message.error(this.$t('bu-fen-shou-quan-shi-bai', [failCount]));
      }
    },
    async handleRevoke(row) {
      const res = await this.$services.permGroupResourceRevoke({
        data: { groupId: this.groupId, groupResourceIds: row.ids },
        msg: this.$t('cao-zuo-cheng-gong')
      });
      if (res.success) {
        await this.getResourceList();
      }
    },
    async getResourceList() {
      this.resourceLoading = true;
      const res = await this.$services.permGroupResourceList({ data: { groupId: this.groupId } });
      this.resourceLoading = false;
      if (res.success) {
        this.resourceList = res.data || [];
      }
    },
    async loadDsList() {
      const res = await this.$services.dmDataSourceListByCondition({ data: { useVisibility: true } });
      if (res.success && Array.isArray(res.data)) {
        const map = {};
        res.data.forEach((ds) => {
          map[ds.id] = {
            name: ds.instanceDesc || ds.instanceId || `#${ds.id}`,
            envName: ds.dsEnvName || '',
            type: ds.dataSourceType || ''
          };
        });
        this.dsMap = map;
      }
    }
  },
  mounted() {
    this.getResourceList();
    this.loadDsList();
    this.loadTree();
  }
};
</script>

<style lang="less" scoped>
.perm-group-resource-tab {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.grant-section {
  display: flex;
  gap: 16px;

  &__tree {
    flex: 1;
    min-width: 0;
    max-height: 400px;
    overflow-y: auto;
    border: 1px solid #eee;
    border-radius: 6px;
    padding: 8px;
  }

  &__labels {
    flex: 1;
    min-width: 0;
    max-height: 400px;
    display: flex;
    flex-direction: column;
    border: 1px solid #eee;
    border-radius: 6px;
    padding: 8px;
  }

  &__panel-title {
    font-size: 14px;
    font-weight: 500;
    color: #181d26;
    margin-bottom: 8px;
    flex-shrink: 0;
  }

  &__settings {
    flex: 0 0 280px;
    display: flex;
    flex-direction: column;
    justify-content: space-between;
  }

  &__submit {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 8px;
  }

  @media (max-width: 1024px) {
    flex-direction: column;

    &__labels,
    &__settings {
      flex: 1;
      width: 100%;
    }
  }
}

.checked-count {
  font-size: 13px;
  color: #41454d;
}

.table-container {
  overflow-x: auto;
}

.resource-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;

  &__summary {
    font-size: 13px;
    color: #41454d;
  }

  &__filters {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
  }
}

.resource-filter {
  width: 150px;

  &--search {
    width: 220px;
  }
}

.ds-group-header {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  user-select: none;

  &__arrow {
    width: 0;
    height: 0;
    border-top: 4px solid transparent;
    border-bottom: 4px solid transparent;
    border-left: 5px solid #41454d;
    transition: transform 0.15s ease;

    &.is-expanded {
      transform: rotate(90deg);
    }
  }

  &__name {
    font-weight: 500;
    color: #181d26;
  }

  &__type {
    font-size: 12px;
    color: #8a9099;
  }

  &__meta {
    margin-left: auto;
    font-size: 12px;
    color: #41454d;
  }
}

.lib-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

:deep(.perm-group-ds-row td) {
  background: #f5f7fa;
}

.auth-labels {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;

  &__all {
    font-size: 13px;
    color: #41454d;
  }
}

.time-range-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.time-preset-btn {
  padding: 4px 12px;
  border: 1px solid #ddd;
  border-radius: 6px;
  background: #fff;
  cursor: pointer;
  font-size: 13px;
  transition: all 0.15s ease;

  &:hover {
    border-color: #181d26;
  }

  &.is-active {
    background: #181d26;
    border-color: #181d26;
    color: #fff;
  }
}

.custom-time {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.time-separator {
  color: #999;
}

.tree-node-label {
  font-size: 14px;
}
</style>
