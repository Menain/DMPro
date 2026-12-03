import {
  UPDATE_GLOBAL_SETTING,
  UPDATE_USERINFO,
  UPDATE_DM_GLOBAL_SETTING,
  UPDATE_MY_AUTH,
  UPDATE_MY_CATALOG,
  UPDATE_RULE_SETTING,
  SET_MENU_ITEMS,
  SET_THEME
} from '@/store/mutationTypes';
import i18n from '@/i18n';
import { createWebSocket, hasWebSocketInstance } from '@/services/socket';
import { services } from '@/services/http';
import { setPageIcon, WEBSIDE_FAVICON } from '@/utils/pluginResource';

const initWebsocket = (globalSetting, loggedIn) => {
  if (hasWebSocketInstance()) {
    return;
  }

  if (!loggedIn) {
    return;
  }

  if (window.location.hash.startsWith('#/initialization')) {
    return;
  }

  if (globalSetting?.systemStatus?.status && globalSetting.systemStatus.status !== 'Ready') {
    return;
  }

  // WS 与 HTTP 走同一个 origin，交给 devServer 的 '/api' 代理（ws: true）转发到后端，
  // 避免把后端地址在构建期写死成浏览器访问不到的 host。
  const wsProtocol = window.location.protocol === 'https:' ? 'wss' : 'ws';

  createWebSocket(`${wsProtocol}://${window.location.host}/api/entry/ws/channel`);
};

export default {
  async getRuleSetting({ commit }) {
    const res = await services.dmSecurityRulesRuleSettingDef();
    if (res.success) {
      commit(UPDATE_RULE_SETTING, { ruleSetting: res.data });
    }
  },
  async getUserInfo({ commit }) {
    const userInfoRes = await services.rdpUserQueryLoginUser();
    if (userInfoRes.success) {
      commit(UPDATE_USERINFO, userInfoRes.data);
      const userAuthRes = await services.rdpUserListMyAuth();
      if (userAuthRes.success) {
        commit(UPDATE_MY_AUTH, userAuthRes.data);
      }
      const catRes = await services.rdpUserListMyAuthCategoryForMenu();
      if (catRes.success) {
        commit(UPDATE_MY_CATALOG, catRes.data);
      }
    }

    const globalSettingRes = await services.getGlobalSettings();
    if (globalSettingRes.success) {
      commit('SET_MENU_ITEMS', {
        myCatLog: this.state.myCatLog,
        myAuth: this.state.myAuth
      });

      commit(UPDATE_GLOBAL_SETTING, globalSettingRes.data);
      initWebsocket(globalSettingRes.data, userInfoRes.success);
      commit(SET_THEME, 'light');
      setPageIcon(WEBSIDE_FAVICON);
      document.title = 'DBMS';
    }
  },
  async getDmGlobalConfig({ commit, state }) {
    const consoleSettingRes = await services.dmConsoleSettings();
    if (consoleSettingRes.success) {
      const dmSetting = consoleSettingRes.data;
      dmSetting.dsSupportNames = consoleSettingRes.data?.dsSupportNames || [];
      dmSetting.fmtConvertDef = consoleSettingRes.data?.fmtConvertDef;

      if (!dmSetting.version && state.dmGlobalSetting?.version) {
        dmSetting.version = state.dmGlobalSetting.version;
      }

      if (dmSetting.personal) {
        i18n.locale = 'zh-CN';
      }

      commit(UPDATE_DM_GLOBAL_SETTING, dmSetting);
    }
  },
  // Theme-related actions
  toggleTheme({ commit, state }) {
    const newTheme = state.theme === 'light' ? 'dark' : 'light';
    commit(SET_THEME, newTheme);
  },
  setTheme({ commit }, theme) {
    commit(SET_THEME, theme);
  },
  initTheme({ commit }) {
    // Follow the system theme by default
    let theme = matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';

    // Prefer the user preference
    if (localStorage.getItem('app-theme')) {
      theme = localStorage.getItem('app-theme');
    }

    if (theme) {
      commit(SET_THEME, theme);
    } else {
      commit(SET_THEME, 'light');
    }
  }
};
