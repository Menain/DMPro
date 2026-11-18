package com.clougence.clouddm.platform.dal.mapper.prodrelease;

import org.apache.ibatis.annotations.Param;

import com.clougence.clouddm.platform.dal.model.prodrelease.DmReleasePublicTokenDO;

public interface DmReleasePublicTokenMapper {

    int insertReserved(@Param("tokenHash") String tokenHash, @Param("puid") String puid,
            @Param("tokenCipher") String tokenCipher);

    int insertIfAbsent(@Param("tokenHash") String tokenHash, @Param("puid") String puid,
            @Param("tokenCipher") String tokenCipher);

    int insertBound(@Param("tokenHash") String tokenHash, @Param("puid") String puid,
            @Param("releaseId") long releaseId, @Param("tokenCipher") String tokenCipher);

    DmReleasePublicTokenDO queryByReleaseId(@Param("releaseId") long releaseId);

    DmReleasePublicTokenDO queryByHash(@Param("tokenHash") String tokenHash);

    int bind(@Param("tokenHash") String tokenHash, @Param("puid") String puid, @Param("releaseId") long releaseId,
            @Param("tokenCipher") String tokenCipher);

    int deleteExpired();
}
