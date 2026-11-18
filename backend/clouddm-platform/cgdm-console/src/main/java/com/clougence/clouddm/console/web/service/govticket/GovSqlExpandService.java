package com.clougence.clouddm.console.web.service.govticket;

import java.util.Collections;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2PrepareSqlVO;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionPlanException;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;
import com.clougence.clouddm.sdk.sql.parser.SqlSessionExpansion;

import jakarta.annotation.Resource;

/**
 * Expands group-leading {@code SET @x = literal} declarations into literals. Purely lexical: no database
 * connection, no EXPLAIN. Every submit entry (console, Open API, bridge) reaches it through acceptSubmit, so
 * the stored SQL never carries session state; the pre-submit confirmation only previews the same result.
 */
@Service
public class GovSqlExpandService {

    @Resource private DbPairDal pairs;
    @Resource private DmDsConfigService configService;

    /** Target datasource of a pair for the given ticket type, or null when the pair is unusable. */
    public Long targetDsId(String ticketType, Long pairId) {
        DmDbPairDO pair = pairId == null ? null : pairs.pairMapper().selectById(pairId);
        if (pair == null) {
            return null;
        }
        return "PROD_DML".equals(ticketType) ? pair.getProdDsId() : pair.getPreDsId();
    }

    /** Database of the pair for this ticket type, used to name the offending group in an error message. */
    private String resolvedDbName(String ticketType, Long pairId) {
        DmDbPairDO pair = pairId == null ? null : pairs.pairMapper().selectById(pairId);
        if (pair == null) {
            return null;
        }
        return "PROD_DML".equals(ticketType) ? pair.getProdDbName() : pair.getPreDbName();
    }

    public GovTicketV2PrepareSqlVO.GroupResult expandGroup(String ticketType, Long pairId, String sql) {
        GovTicketV2PrepareSqlVO.GroupResult result = new GovTicketV2PrepareSqlVO.GroupResult();
        result.setPairId(pairId);
        result.setExpandedSql(sql);
        if (sql == null || sql.indexOf('@') < 0) {
            return result;
        }
        Long dsId = targetDsId(ticketType, pairId);
        if (dsId == null) {
            return result;
        }
        DataSourceConfig config = configService.fetchDsConfigFromExists(dsId);
        SplitAnalysisSpi spi = configService.fetchSqlEngineSpi(config)
            .splitAnalysisSpi(configService.fetchSqlParserParameters(config, Collections.emptyMap()));
        if (!spi.supportsSessionExpansion()) {
            return result;
        }
        SqlSessionExpansion expansion;
        try {
            expansion = spi.expandSessionDeclarations(sql);
        } catch (SqlExecutionPlanException e) {
            // Locate the group first: a ticket holds several groups and a bare line number cannot tell
            // the applicant which one to edit.
            String dbName = resolvedDbName(ticketType, pairId);
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SESSION_EXPANSION_INVALID.name(),
                dbName == null ? "-" : dbName, e.getReason(), e.getStatementOrder(), e.getLine(), e.getColumn(),
                e.getOffendingLine() == null ? "-" : e.getOffendingLine()));
        }
        if (!expansion.isChanged()) {
            return result;
        }
        result.setChanged(true);
        result.setExpandedSql(expansion.getSql());
        for (var d : expansion.getDeclarations()) {
            GovTicketV2PrepareSqlVO.Declaration out = new GovTicketV2PrepareSqlVO.Declaration();
            out.setVariable(d.getVariable());
            out.setLiteral(d.getLiteral());
            out.setLine(d.getLine());
            out.setColumn(d.getColumn());
            result.getDeclarations().add(out);
        }
        return result;
    }
}
