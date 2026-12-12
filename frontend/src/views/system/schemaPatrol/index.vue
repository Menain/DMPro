<template>
  <div class="page-shell schema-patrol-shell">
    <div class="patrol-tab-bar">
      <AppPageTabs :model-value="activeTab" :tabs="tabs" @change="handleTabChange" />
    </div>
    <PreProdPatrolPane v-if="isPreProdTab" />
    <ProdSchemaArchivePane v-else-if="isArchiveTab" />
    <ProdPocPatrolPane v-else />
  </div>
</template>

<script>
import AppPageTabs from '@/components/layout/AppPageTabs';
import PreProdPatrolPane from './components/PreProdPatrolPane';
import ProdSchemaArchivePane from './components/ProdSchemaArchivePane';
import ProdPocPatrolPane from './components/ProdPocPatrolPane';

const TAB_PRE_PROD = 'preProd';
const TAB_PROD_ARCHIVE = 'prodArchive';
const TAB_PROD_POC = 'prodPoc';

export default {
  name: 'Management_SchemaPatrol',
  components: { AppPageTabs, PreProdPatrolPane, ProdSchemaArchivePane, ProdPocPatrolPane },
  data() {
    return {
      activeTab: TAB_PRE_PROD
    };
  },
  computed: {
    isPreProdTab() {
      return this.activeTab === TAB_PRE_PROD;
    },
    isArchiveTab() {
      return this.activeTab === TAB_PROD_ARCHIVE;
    },
    tabs() {
      return [
        { name: TAB_PRE_PROD, label: this.$t('patrol-tab-pre-prod') },
        { name: TAB_PROD_ARCHIVE, label: this.$t('patrol-tab-prod-archive') },
        { name: TAB_PROD_POC, label: this.$t('patrol-tab-prod-poc') }
      ];
    }
  },
  methods: {
    handleTabChange(tab) {
      this.activeTab = tab;
    }
  }
};
</script>

<style lang="less" scoped>
.patrol-tab-bar {
  padding: 0 20px;
}
</style>
