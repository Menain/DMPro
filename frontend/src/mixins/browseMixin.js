import appLogger from '@/utils/logger';

// Effective data-auth labels per node path, so repeated right-clicks on the same node do not re-ask
// the backend. Grants rarely change mid-session and this only drives menu visibility; the server
// still enforces the real check on every action.
const NODE_AUTH_CACHE_TTL = 60 * 1000;
const nodeAuthCache = new Map();

const browseMixin = {
  methods: {
    browseGenLevelsData(node, levels = node.levels, field = 'id') {
      return levels.map((level) => node[level][field]);
    },
    /**
     * Labels the login user holds on one browse node, or null when the lookup failed — callers must
     * keep every menu entry in that case rather than hiding operations on a transient error.
     */
    async browseLoadNodeAuths(levels, targetName = '') {
      const cacheKey = `${levels.join('/')}|${targetName}`;
      const cached = nodeAuthCache.get(cacheKey);
      if (cached && Date.now() - cached.at < NODE_AUTH_CACHE_TTL) {
        return cached.labels;
      }

      try {
        const res = await this.$services.dmBrowseActionsNodeAuths({ data: { levels, targetName } });
        if (res.success && Array.isArray(res.data)) {
          nodeAuthCache.set(cacheKey, { at: Date.now(), labels: res.data });
          return res.data;
        }
      } catch (e) {
        appLogger.debug('browseLoadNodeAuths failed', e);
      }
      return null;
    },
    /** Drop menu entries whose data auth the user does not hold; entries without one always stay. */
    browseFilterMenusByAuth(menus, labels) {
      if (!labels) {
        return menus;
      }
      return menus.filter((menu) => !menu.dataAuth || labels.includes(menu.dataAuth));
    },
    /** True when any entry is gated by data auth — lets callers skip the lookup for pure navigation menus. */
    browseMenusNeedAuth(menus) {
      return menus.some((menu) => menu.dataAuth);
    },
    browseGenLevelsDataKey(node, levels = node.levels, field = 'id') {
      return levels.map((level) => `\`${node[level][field]}\``).join('.');
    },
    async browseGenAction(
      actionType,
      levels,
      callback = null,
      other = {
        targetType: '',
        targetName: '',
        targetNewName: '',
        options: {}
      }
    ) {
      const { targetType, targetName, targetNewName, options, targetExactName } = other;
      const data = {
        levels,
        targetType,
        targetName,
        targetNewName,
        actionType,
        options,
        targetExactName
      };

      const res = await this.$services.dmBrowseActionsGenAction({ data });

      if (res.success) {
        const { sql = '', danger = false } = res.data;
        const { permission = false, permissionI18n = '' } = res;

        if (callback) {
          callback(permission, danger, sql, data);
        }
      }
    },
    async browseDoAction(data, callback = null, callbackFail = null) {
      try {
        const res = await this.$services.dmBrowseActionsDoAction({ data });

        if (res.success) {
          if (callback) {
            callback();
          }
        } else {
          if (callbackFail) {
            callbackFail();
          }
        }
      } catch (e) {
        if (callbackFail) {
          callbackFail();
        }
      }
    }
  }
};

export default browseMixin;
