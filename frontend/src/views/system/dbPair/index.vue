<template>
  <div class="page-shell db-pair-shell">
    <div class="pair-tab-bar">
      <AppPageTabs :model-value="activeTab" :tabs="tabs" @change="handleTabChange" />
    </div>
    <PairListPane v-if="isPreProdTab" />
    <PocBindingPane v-else />
  </div>
</template>

<script>
import AppPageTabs from '@/components/layout/AppPageTabs';
import PairListPane from './components/PairListPane';
import PocBindingPane from './components/PocBindingPane';

const TAB_PRE_PROD = 'preProd';
const TAB_PROD_POC = 'prodPoc';

export default {
  name: 'Management_DbPair',
  components: { AppPageTabs, PairListPane, PocBindingPane },
  data() {
    return {
      activeTab: TAB_PRE_PROD
    };
  },
  computed: {
    isPreProdTab() {
      return this.activeTab === TAB_PRE_PROD;
    },
    tabs() {
      return [
        { name: TAB_PRE_PROD, label: this.$t('pair-tab-pre-prod') },
        { name: TAB_PROD_POC, label: this.$t('pair-tab-prod-poc') }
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
.pair-tab-bar {
  padding: 0 20px;
}
</style>
