package com.clougence.clouddm.platform.dal.mapper.prodrelease;

import org.apache.ibatis.annotations.Param;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmReleaseSelectionCreateDO;

public interface DmReleaseSelectionCreateMapper {
    int reserve(DmReleaseSelectionCreateDO row);
    DmReleaseSelectionCreateDO lockByRequestKey(@Param("requestKey") String requestKey);
    int complete(DmReleaseSelectionCreateDO row);
}
