package com.clougence.clouddm.console.web.controller.slowsql;

import static com.clougence.clouddm.console.web.global.jwtsession.RequestAuth.AuthStrategy.Ignore;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.auth.DmResAuthService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nRdpMsgKeys;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.slowsql.SlowSqlAdviceFO;
import com.clougence.clouddm.console.web.model.fo.slowsql.SlowSqlTopQueryFO;
import com.clougence.clouddm.console.web.model.vo.slowsql.SlowSqlAdviceVO;
import com.clougence.clouddm.console.web.model.vo.slowsql.SlowSqlInstanceVO;
import com.clougence.clouddm.console.web.model.vo.slowsql.SlowSqlTopListVO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.console.web.service.slowsql.SlowSqlService;
import com.clougence.clouddm.sdk.security.auth.AuthKind;
import com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * Slow SQL query controller backed by Tencent Cloud DBbrain.
 * <p>
 * The slow-log surface is datasource-scoped: every instance and every query is limited to the
 * datasources the caller holds an effective authorization on. A production datasource grants nobody
 * direct access by design, so a caller authorized on a pair's PRE datasource may also read that
 * pair's production side (same reachability rule as the governance OpenAPI). Without this the
 * endpoint would expose other users' SQL text (including literal values) to any logged-in account.
 */
@RestController
@RequestMapping(value = DmControllerUrlPrefix.CONSOLE_PREFIX + "/slowSql")
@Slf4j
public class SlowSqlController {

    @Resource
    private SlowSqlService     slowSqlService;
    @Resource
    private DmResAuthService   dmResAuthService;
    @Resource
    private DbPairService      dbPairService;

    @RequestMapping(value = "/listInstances", method = RequestMethod.POST)
    @RequestAuth(strategy = Ignore)
    public ResWebData<List<SlowSqlInstanceVO>> listInstances(HttpServletRequest request) {
        Set<Long> authedDsIds = authedDsIds(request);
        List<SlowSqlInstanceVO> instances = slowSqlService.listInstances().stream()
            .filter(instance -> authedDsIds.contains(instance.getDsId()))
            .collect(Collectors.toList());
        return ResWebDataUtils.buildSuccess(instances);
    }

    @RequestMapping(value = "/listTopSqls", method = RequestMethod.POST)
    @RequestAuth(strategy = Ignore)
    public ResWebData<SlowSqlTopListVO> listTopSqls(@RequestBody SlowSqlTopQueryFO fo, HttpServletRequest request) {
        checkDsAccess(authedDsIds(request), fo.getDsId());
        return ResWebDataUtils.buildSuccess(slowSqlService.listTopSqls(fo));
    }

    @RequestMapping(value = "/sqlAdvice", method = RequestMethod.POST)
    @RequestAuth(strategy = Ignore)
    public ResWebData<SlowSqlAdviceVO> sqlAdvice(@RequestBody SlowSqlAdviceFO fo, HttpServletRequest request) {
        checkDsAccess(authedDsIds(request), fo.getDsId());
        return ResWebDataUtils.buildSuccess(slowSqlService.sqlAdvice(fo));
    }

    private Set<Long> authedDsIds(HttpServletRequest request) {
        String uid = (String) request.getAttribute(RdpUserService.UID);
        List<Long> dsIds = dmResAuthService.listResByUserContainAnyAuth(uid, AuthKind.DataSource);
        Set<Long> result = dsIds == null ? new HashSet<>() : new HashSet<>(dsIds);
        result.addAll(dbPairService.prodDsIdsReachableThrough(result));
        return result;
    }

    private void checkDsAccess(Set<Long> authedDsIds, Long dsId) {
        if (dsId == null || !authedDsIds.contains(dsId)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.AUTH_NO_AUTH_ERROR.name(), SecDataAuthLabel.DM_DAUTH_QUERY));
        }
    }
}
