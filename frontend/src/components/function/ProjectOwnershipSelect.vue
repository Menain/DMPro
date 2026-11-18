<template>
  <div class="ownership-select">
    <Select :model-value="projectId" clearable filterable :placeholder="$t('ownership-project')" @on-change="changeProject">
      <Option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</Option>
    </Select>
    <Select :model-value="modelValue" clearable filterable :disabled="!projectId" :placeholder="$t('ownership-group')" @on-change="changeGroup">
      <Option v-for="group in groups" :key="group.id" :value="group.id">{{ group.name }}</Option>
    </Select>
  </div>
</template>

<script>
export default {
  name: 'ProjectOwnershipSelect',
  props: {
    modelValue: { type: Number, default: null },
    projectId: { type: Number, default: null },
    activeOnly: { type: Boolean, default: true }
  },
  emits: ['update:modelValue', 'update:projectId', 'change'],
  data() {
    return { dictionary: { projects: [], groups: [] } };
  },
  computed: {
    projects() {
      return this.dictionary.projects.filter((p) => !this.activeOnly || p.enabled);
    },
    groups() {
      return this.dictionary.groups.filter((g) => g.projectId === this.projectId && (!this.activeOnly || g.enabled));
    }
  },
  async mounted() {
    const res = await this.$services.ownershipList({ data: {} });
    if (res.success) this.dictionary = res.data;
  },
  methods: {
    changeProject(value) {
      this.$emit('update:projectId', value || null);
      this.$emit('update:modelValue', null);
      this.$emit('change', { projectId: value || null, projectGroupId: null });
    },
    changeGroup(value) {
      this.$emit('update:modelValue', value || null);
      this.$emit('change', { projectId: this.projectId, projectGroupId: value || null });
    }
  }
};
</script>

<style scoped lang="less">
.ownership-select {
  display: flex;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
  > * {
    flex: 1 1 180px;
    min-width: 160px;
  }
}
</style>
