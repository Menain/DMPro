package com.clougence.clouddm.console.web.service.govticket;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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

    // Capability memo (dialect plugins that do not implement session expansion — PG, Oracle, ...).
    // Those dialects still legitimately contain '@' outside literals (PG's @>, @@, @? operators),
    // so they reach expandGroup; without this memo every such call paid the ds-config +
    // parser-parameter resolution only to be told "unsupported". Supports-expansion is a plugin
    // fact (changes with a plugin upgrade/restart), hence a generous TTL.
    private static final long               EXPANSION_SUPPORT_TTL_MS = 10 * 60_000L;
    private final Map<Long, ExpansionSupport> expansionSupportCache  = new ConcurrentHashMap<>();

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

    /**
     * Cheap lexical gate in front of {@link #expandGroup}: true only when the SQL text carries an
     * {@code @} OUTSIDE string literals and comments. A plain {@code indexOf('@')} also matches
     * addresses inside data-fix INSERT literals ({@code 'a@b.com'}), which made every such
     * precheck pay a full expansion walk (and, before the parser-parameter cache, a remote
     * session) for nothing. Inside literals/comments an {@code @} cannot be a session variable,
     * so ignoring them keeps the guard semantics unchanged.
     */
    public static boolean mayCarrySessionVariable(String sql) {
        if (sql == null || sql.indexOf('@') < 0) {
            return false;
        }
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = skipQuoted(sql, i, c);
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-'
                && (i + 2 >= n || Character.isWhitespace(sql.charAt(i + 2)))) {
                // MySQL only treats "--" as a comment when followed by whitespace/EOL; keeping the
                // stricter rule avoids swallowing a real "@x" after an expression like 1--2.
                int end = sql.indexOf('\n', i + 2);
                i = end < 0 ? n : end + 1;
            } else if (c == '#') {
                int end = sql.indexOf('\n', i + 1);
                i = end < 0 ? n : end + 1;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else if (c == '@') {
                return true;
            } else {
                i++;
            }
        }
        return false;
    }

    /** Index just past the quoted run that starts at {@code open} (doubled quotes and backslashes escape). */
    private static int skipQuoted(String sql, int open, char quote) {
        int i = open + 1;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\\' && quote != '`') {
                i += 2; // backslash escape is not interpreted inside backtick identifiers
                continue;
            }
            if (c == quote) {
                if (i + 1 < n && sql.charAt(i + 1) == quote) {
                    i += 2; // doubled quote
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return n;
    }

    public GovTicketV2PrepareSqlVO.GroupResult expandGroup(String ticketType, Long pairId, String sql) {
        GovTicketV2PrepareSqlVO.GroupResult result = new GovTicketV2PrepareSqlVO.GroupResult();
        result.setPairId(pairId);
        result.setExpandedSql(sql);
        if (!mayCarrySessionVariable(sql)) {
            return result;
        }
        Long dsId = targetDsId(ticketType, pairId);
        if (dsId == null) {
            return result;
        }
        long now = System.currentTimeMillis();
        ExpansionSupport cachedSupport = expansionSupportCache.get(dsId);
        if (cachedSupport != null && now - cachedSupport.atMillis < EXPANSION_SUPPORT_TTL_MS
            && !cachedSupport.supported) {
            return result; // dialect without session expansion — nothing to resolve
        }
        DataSourceConfig config = configService.fetchDsConfigFromExists(dsId);
        SplitAnalysisSpi spi = configService.fetchSqlEngineSpi(config)
            .splitAnalysisSpi(configService.fetchSqlParserParameters(config, Collections.emptyMap()));
        boolean supported = spi.supportsSessionExpansion();
        if (expansionSupportCache.size() > 1024) {
            expansionSupportCache.entrySet().removeIf(e -> now - e.getValue().atMillis >= EXPANSION_SUPPORT_TTL_MS);
        }
        expansionSupportCache.put(dsId, new ExpansionSupport(supported, now));
        if (!supported) {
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

    private record ExpansionSupport(boolean supported, long atMillis) {
    }
}
