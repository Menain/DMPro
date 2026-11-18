import { createRouter, createWebHashHistory } from 'vue-router';
import UserCenter from '@/views/system/UserCenter';
import Preference from '@/views/system/Preference';
import Ticket from '@/views/ticket';
import System from './system';
import store from '@/store';

async function fetchMyAuthIfNeeded() {
  if (store.state.myAuth.length) {
    return;
  }

  try {
    const res = await fetch('/api/entry/user/listMyAuth', {
      method: 'POST',
      credentials: 'include',
      headers: {
        'Content-Type': 'application/json'
      },
      body: '{}'
    });
    const payload = await res.json();
    if (payload?.success && Array.isArray(payload.data)) {
      store.commit('UPDATE_MY_AUTH', payload.data);
    }
  } catch {
    // Auth will be rejected below when the probe fails.
  }
}

const systemChildren = [
  {
    path: '/settings/preferences',
    name: '/settings/preferences',
    component: Preference,
    meta: { requiredAuth: 'RDP_PRI_USER_KV_CONF_R' }
  },
  {
    path: 'preference',
    redirect: '/settings/preferences'
  }
].concat(System);

const routes = [
  {
    path: '/login',
    name: 'Login',
    component: () => import(/* webpackChunkName: "login" */ '@/views/login/index'),
    meta: { directOidc: true }
  },
  {
    path: '/dologin',
    name: 'DoLogin',
    component: () => import(/* webpackChunkName: "login" */ '@/views/login/index')
  },
  {
    path: '/public/tickets',
    name: 'PublicTicketSelection',
    component: () => import(/* webpackChunkName: "db-change-public" */ '@/views/dbChange/publicTicketSelection')
  },
  {
    path: '/public/release/:releaseId?',
    name: 'PublicReleaseDetail',
    component: () => import(/* webpackChunkName: "db-change-public" */ '@/views/dbChange/publicReleaseDetail')
  },
  {
    path: '/',
    name: 'Home',
    component: () => import(/* webpackChunkName: "login" */ '@/views/home/index'),
    children: [
      {
        path: 'sql',
        name: 'SQL',
        component: () => import(/* webpackChunkName: "sql" */ '@/views/sql/index')
      },
      {
        path: 'cicd',
        name: 'CICD',
        component: () => import(/* webpackChunkName: "cicd" */ '@/views/cicd/index')
      },
      {
        path: 'cicd/create',
        name: 'cicd/create',
        component: () => import(/* webpackChunkName: "cicd-release-flow" */ '@/views/cicd/ReleaseFlowPage'),
        meta: { requiredAuth: 'DM_CICD_FLOW_MANAGE' }
      },
      {
        path: 'cicd/:id/release-flow/add',
        name: 'cicd/release-flow/add',
        component: () => import(/* webpackChunkName: "cicd-release-flow" */ '@/views/cicd/ReleaseFlowPage'),
        meta: { requiredAuth: 'DM_CICD_FLOW_MANAGE' }
      },
      {
        path: 'cicd/:id/change-records',
        redirect: (to) => `/cicd/${to.params.id}`
      },
      {
        path: 'cicd/:id/config',
        name: 'cicd/config',
        component: () => import(/* webpackChunkName: "cicd-release-flow-config" */ '@/views/cicd/flowConfig')
      },
      {
        path: 'cicd/change/:id',
        redirect: (to) => (to.query.flowId ? `/cicd/${to.query.flowId}` : '/cicd')
      },
      {
        path: 'cicd/:id',
        name: 'cicd/id',
        component: () => import(/* webpackChunkName: "ticket" */ '../views/cicd/flowDetail')
      },
      {
        path: 'ticket',
        name: 'Ticket',
        component: Ticket,
        beforeEnter: (to) => {
          if (to.query.govV2 === '1' || to.query.prefill === '1') {
            return { path: '/ticket_create', query: to.query };
          }
        }
      },
      {
        path: '/ticket/:id',
        name: 'Ticket/id',
        component: () => import(/* webpackChunkName: "ticket" */ '../views/ticket/ticketDetail')
      },
      {
        path: '/ticket_create',
        name: 'Ticket_create',
        component: () => import(/* webpackChunkName: "ticket" */ '../views/ticket/ticket')
      },
      {
        path: 'dbChange/ledger',
        name: 'DbChange_Ledger',
        component: () => import(/* webpackChunkName: "db-change" */ '../views/dbChange/ledger'),
        meta: { requiredAuth: 'RDP_WORKER_ORDER_READ' }
      },
      {
        path: 'dbChange/ledger/detail',
        name: 'DbChange_Ledger_Detail',
        component: () => import(/* webpackChunkName: "db-change" */ '../views/dbChange/ledgerDetail'),
        meta: { requiredAuth: 'RDP_WORKER_ORDER_READ' }
      },
      {
        path: 'dbChange/release',
        name: 'DbChange_Release',
        component: () => import(/* webpackChunkName: "db-change" */ '../views/dbChange/release'),
        meta: { requiredAuth: 'RDP_WORKER_ORDER_READ' }
      },
      {
        path: 'dbChange/release/:releaseId',
        name: 'DbChange_Release_Detail',
        component: () => import(/* webpackChunkName: "db-change" */ '../views/dbChange/releaseDetail'),
        meta: { requiredAuth: 'RDP_WORKER_ORDER_READ' }
      },
      {
        path: 'slowSql',
        name: 'SlowSql',
        component: () => import(/* webpackChunkName: "slow-sql" */ '../views/slowSql/index')
      },
      {
        path: 'session',
        name: 'SessionManage',
        component: () => import(/* webpackChunkName: "session" */ '../views/session/index'),
        meta: { requiredAuth: 'DM_SESSION_READ' }
      },
      {
        path: 'lockAnalysis',
        name: 'LockAnalysis',
        component: () => import(/* webpackChunkName: "lock-analysis" */ '../views/lockAnalysis/index'),
        meta: { requiredAuth: 'DM_LOCK_READ' }
      },
      {
        path: 'space',
        name: 'SpaceUsage',
        component: () => import(/* webpackChunkName: "space" */ '../views/space/index'),
        meta: { requiredAuth: 'DM_SPACE_READ' }
      },
      {
        path: 'dmdatasource',
        name: 'System_DataSource_list',
        redirect: '/datasource'
      },
      {
        path: 'dmspeclist',
        redirect: (to) => ({
          path: '/data-access/rules',
          query: {
            ...to.query,
            tab: 'security'
          },
          hash: to.hash
        })
      },
      {
        path: 'dmspec/:specId',
        redirect: (to) => ({
          path: `/system/dmspec/${to.params.specId}`,
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmspec/:specId/rule/:ruleId/range',
        redirect: (to) => ({
          path: `/system/dmspec/${to.params.specId}/rule/${to.params.ruleId}/range`,
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmspec/:specId/rule/:ruleId/detail',
        redirect: (to) => ({
          path: `/system/dmspec/${to.params.specId}/rule/${to.params.ruleId}/detail`,
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmrulelist',
        redirect: (to) => ({
          path: '/data-access/rules',
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmrule/create',
        redirect: (to) => ({
          path: '/data-access/rules/create',
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmrule/detail/:id',
        redirect: (to) => ({
          path: `/data-access/rules/detail/${to.params.id}`,
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmmachine',
        redirect: (to) => ({
          path: '/data-access/cluster',
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: 'dmmachine/list/:clusterId',
        redirect: (to) => ({
          path: `/data-access/cluster/list/${to.params.clusterId}`,
          query: to.query,
          hash: to.hash
        })
      },
      {
        path: '/userCenter',
        name: 'userCenter',
        component: UserCenter
      },
      {
        path: 'system',
        name: 'System',
        component: () => import(/* webpackChunkName: "system" */ '@/views/system/index'),
        children: systemChildren
      }
    ]
  },
  {
    path: '/initialization',
    name: 'Initialization',
    component: () => import(/* webpackChunkName: "initialization" */ '@/views/initialization/index')
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/sql'
  }
];

const router = createRouter({
  history: createWebHashHistory(process.env.BASE_URL),
  routes
});

router.beforeEach(async (to, from, next) => {
  const requiredAuth = to.meta.requiredAuth;
  if (requiredAuth) {
    await fetchMyAuthIfNeeded();
  }

  if (requiredAuth && !store.state.myAuth.includes(requiredAuth)) {
    next({ path: store.state.defaultRedirectUrl || '/sql', replace: true });
    return;
  }

  if (to.matched.some((record) => record.meta.subAccountOnly)) {
    if (store.state.userInfo?.accountType === 'PRIMARY_ACCOUNT') {
      next({ path: store.state.defaultRedirectUrl || '/sql', replace: true });
      return;
    }
  }

  if (
    to.matched.some((record) => record.meta.primaryOrMaintainerOnly) &&
    store.state.userInfo?.accountType !== 'PRIMARY_ACCOUNT' &&
    store.state.userInfo?.isMaintainer !== true
  ) {
    next({ path: store.state.defaultRedirectUrl || '/sql', replace: true });
    return;
  }
  next();
});

export default router;
