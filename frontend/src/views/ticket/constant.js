import i18n from '../../i18n';

const APPROV_BIZ_MAP = {
  DATA_SOURCE_AUTH: i18n.global.t('quan-xian-gong-dan'),
  DM_QUERY: i18n.global.t('sql-gong-dan'),
  DM_CHANGE: i18n.global.t('bian-geng-gong-dan'),
  DM_PROD_RELEASE: i18n.global.t('sheng-chan-fa-bu-dan')
};

// 治理工单 v2 起单页的一次性预填草稿。列表「复制工单」写入、起单页读取后立即删除，
// 两侧必须共用同一个 key（写入方与读取方分属 index.vue 与 GovTicketV2Create.vue）。
const GOV_TICKET_PREFILL_KEY = 'cgdm.govTicketPrefill.v2';
const GOV_TICKET_PREFILL_TTL_MS = 10 * 60 * 1000;

export { APPROV_BIZ_MAP, GOV_TICKET_PREFILL_KEY, GOV_TICKET_PREFILL_TTL_MS };
