<template>
  <div class="page-shell ownership-settings">
    <div class="page-shell__body">
      <section class="page-section">
        <div class="ownership-toolbar">
          <div>
            <div class="page-section__title">{{ $t('ownership-project') }}</div>
            <p>{{ $t('ownership-config-hint') }}</p>
          </div>
          <Button @click="openProject()">{{ $t('ownership-add-project') }}</Button>
        </div>
        <Table :loading="loading" :columns="projectColumns" :data="dictionary.projects" border>
          <template #enabled="{ row }">{{ row.enabled ? $t('ownership-enabled') : $t('ownership-disabled') }}</template>
          <template #action="{ row }">
            <Button type="text" @click="openProject(row)">{{ $t('bian-ji') }}</Button>
          </template>
        </Table>
      </section>
      <section class="page-section ownership-groups">
        <div class="ownership-toolbar">
          <div class="page-section__title">{{ $t('ownership-group') }}</div>
          <Button type="primary" :disabled="dictionary.projects.length === 0" @click="openGroup()">{{ $t('ownership-add-group') }}</Button>
        </div>
        <Select v-model="filterProjectId" clearable :placeholder="$t('ownership-project')" class="ownership-filter">
          <Option v-for="project in dictionary.projects" :key="project.id" :value="project.id">{{ project.name }}</Option>
        </Select>
        <Table :loading="loading" :columns="groupColumns" :data="filteredGroups" border>
          <template #project="{ row }">{{ projectName(row.projectId) }}</template>
          <template #enabled="{ row }">{{ row.enabled ? $t('ownership-enabled') : $t('ownership-disabled') }}</template>
          <template #action="{ row }">
            <Button type="text" @click="openGroup(row)">{{ $t('bian-ji') }}</Button>
          </template>
        </Table>
      </section>
    </div>
    <Modal v-model="editing" :title="isGroup ? $t('ownership-group') : $t('ownership-project')" :mask-closable="!saving">
      <Form :key="formGeneration" ref="editForm" :model="draft" :rules="rules" label-position="top" class="ownership-form">
        <FormItem v-if="isGroup" :label="$t('ownership-project')" prop="projectId">
          <Select v-model="draft.projectId" :disabled="!!draft.id">
            <Option v-for="project in dictionary.projects" :key="project.id" :value="project.id">{{ project.name }}</Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('ownership-code')" prop="code"><Input v-model="draft.code" :maxlength="64" /></FormItem>
        <FormItem :label="$t('ownership-name')" prop="name"><Input v-model="draft.name" :maxlength="128" /></FormItem>
        <FormItem :label="$t('ownership-enabled')"><i-switch v-model="draft.enabled" /></FormItem>
      </Form>
      <template #footer>
        <Button :disabled="saving" @click="editing = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :loading="saving" @click="save">{{ $t('bao-cun') }}</Button>
      </template>
    </Modal>
  </div>
</template>

<script>
export default {
  name: 'ProjectOwnershipSettings',
  data() {
    const required = { required: true, whitespace: true, message: this.$t('ownership-value-required'), trigger: 'blur' };
    return {
      dictionary: { projects: [], groups: [] },
      formGeneration: 0,
      loading: false,
      saving: false,
      editing: false,
      isGroup: false,
      filterProjectId: null,
      draft: { id: null, projectId: null, code: '', name: '', enabled: true },
      rules: {
        code: [required],
        name: [required],
        projectId: [{ required: true, type: 'number', message: this.$t('ownership-value-required'), trigger: 'change' }]
      }
    };
  },
  computed: {
    projectColumns() {
      return [
        { title: this.$t('ownership-code'), key: 'code', minWidth: 160 },
        { title: this.$t('ownership-name'), key: 'name', minWidth: 180 },
        { title: this.$t('ownership-enabled'), slot: 'enabled', width: 120 },
        { title: this.$t('cao-zuo'), slot: 'action', width: 100 }
      ];
    },
    groupColumns() {
      return [{ title: this.$t('ownership-project'), slot: 'project', minWidth: 160 }, ...this.projectColumns];
    },
    filteredGroups() {
      return this.dictionary.groups.filter((g) => !this.filterProjectId || g.projectId === this.filterProjectId);
    }
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      this.loading = true;
      try {
        const res = await this.$services.ownershipList({ data: {} });
        if (res.success) this.dictionary = res.data;
      } finally {
        this.loading = false;
      }
    },
    projectName(id) {
      return this.dictionary.projects.find((p) => p.id === id)?.name || '-';
    },
    openProject(row) {
      this.open(false, row);
    },
    openGroup(row) {
      this.open(true, row);
    },
    open(isGroup, row) {
      this.isGroup = isGroup;
      this.draft = row ? { ...row } : { id: null, projectId: this.filterProjectId, code: '', name: '', enabled: true };
      this.editing = true;
      this.formGeneration += 1;
    },
    async save() {
      if (this.saving || !(await this.$refs.editForm.validate())) return;
      this.saving = true;
      try {
        const method = this.isGroup ? 'ownershipSaveGroup' : 'ownershipSaveProject';
        const res = await this.$services[method]({ data: { ...this.draft, code: this.draft.code.trim(), name: this.draft.name.trim() } });
        if (res.success) {
          this.editing = false;
          await this.load();
        }
      } finally {
        this.saving = false;
      }
    }
  }
};
</script>

<style scoped lang="less">
.ownership-toolbar {
  display: flex;
  gap: 24px;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  margin-bottom: 24px;
}
.ownership-toolbar p {
  margin: 8px 0 0;
  color: var(--text-color-secondary);
}
.ownership-groups {
  margin-top: 32px;
}
.ownership-filter {
  width: 260px;
  max-width: 100%;
  margin-bottom: 16px;
}
.ownership-form {
  padding: 16px 0;
}
</style>
