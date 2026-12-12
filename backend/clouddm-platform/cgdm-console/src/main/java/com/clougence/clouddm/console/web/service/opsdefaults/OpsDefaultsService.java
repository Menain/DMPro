package com.clougence.clouddm.console.web.service.opsdefaults;

import com.clougence.clouddm.console.web.model.vo.ops.OpsDiagnosticsDefaultsVO;

public interface OpsDefaultsService {

    /** Effective landing defaults; an empty VO when nothing was configured. */
    OpsDiagnosticsDefaultsVO getDefaults();

    /** Replaces the landing defaults (admin-only surface). */
    void saveDefaults(OpsDiagnosticsDefaultsVO defaults);
}