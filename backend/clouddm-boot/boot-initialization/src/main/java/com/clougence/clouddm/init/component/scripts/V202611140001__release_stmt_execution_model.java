package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Release statements decide gh-ost / DML batch per execution unit at production run time (model 2). */
public class V202611140001__release_stmt_execution_model extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("ALTER TABLE dm_prod_release_stmt ADD COLUMN execution_model_version int NULL");
    }
}
