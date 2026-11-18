package com.clougence.clouddm.platform.dal.mapper.approval;

import org.apache.ibatis.annotations.Param;
import com.clougence.clouddm.platform.dal.model.approval.DmTicketSelectionLinkDO;

public interface DmTicketSelectionLinkMapper {
    DmTicketSelectionLinkDO queryBySelection(@Param("selectionHash") String selectionHash);
    DmTicketSelectionLinkDO queryByToken(@Param("tokenHash") String tokenHash);
    int insertOrRenew(DmTicketSelectionLinkDO row);
    int deleteExpired();
}
