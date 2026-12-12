package com.clougence.clouddm.platform.dal.mapper.govticket;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.clougence.clouddm.platform.dal.model.govticket.DmGovSubmissionTaskDO;

public interface DmGovSubmissionTaskMapper {
    int insert(DmGovSubmissionTaskDO task);
    int insertIfAbsent(DmGovSubmissionTaskDO task);
    String lockApplicant(@Param("uid") String uid);
    DmGovSubmissionTaskDO byKey(@Param("key") String key);
    List<Long> listDue();
    DmGovSubmissionTaskDO queryById(@Param("id") long id);
    DmGovSubmissionTaskDO lockById(@Param("id") long id);
    DmGovSubmissionTaskDO latestForTicket(@Param("ticketId") long ticketId);
    int claim(@Param("id") long id, @Param("token") String token);
    int finish(@Param("id") long id, @Param("token") String token,
               @Param("status") String status, @Param("error") String error);
    /** Administrator abort: terminal FAILED for a PENDING/RUNNING task, without needing the claim token. */
    int cancel(@Param("id") long id, @Param("error") String error);
}
