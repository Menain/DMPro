package com.clougence.clouddm.api.sidecar.autoexec;

import java.util.List;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlUnitStatementResultDTO {
    /** 工单/发布单只需回显一小段查询结果，展示行数与下发读取行数共用这一个上限。 */
    public static final int   RESULT_ROW_LIMIT  = 200;

    /**
     * 结果随执行计划状态 JSON 整体落库，每次进度更新都要重写一遍。
     * 宽表 × 长文本会让 200 行的体积失控，这里再加一道字符预算兜底。
     */
    public static final int   RESULT_CHAR_LIMIT = 100_000;

    private int               statementOrder;
    private String            status;
    private String            message;
    private Long              affectedRows;
    private long              startedAt;
    private long              finishedAt;
    private Long              startedAtMicros;
    private Long              finishedAtMicros;
    /** SELECT 语句的列名；非查询语句为 null，前端据此决定是否提供结果查看入口。 */
    private List<String>      columns;
    private List<List<String>> rows;
    /** 语句返回的行数超过 RESULT_ROW_LIMIT，rows 只保留了前面一部分。 */
    private boolean           rowsTruncated;
}
