package com.clougence.clouddm.console.web.model.vo.skill;

import java.util.List;

import lombok.Data;

/** Version manifest of the dbms-ai-sql skill package served by the console. */
@Data
public class SkillVersionVO {

    private String            version;

    private String            bundleSha256;

    private List<SkillFileVO> files;

    @Data
    public static class SkillFileVO {

        private String name;

        private long   size;

        private String sha256;
    }
}