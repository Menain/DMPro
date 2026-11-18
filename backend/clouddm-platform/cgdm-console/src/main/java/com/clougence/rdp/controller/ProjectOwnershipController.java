package com.clougence.rdp.controller;

import org.springframework.web.bind.annotation.*;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.ownership.OwnershipConfigFO;
import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;

@RestController
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/ownership")
public class ProjectOwnershipController {
    @Resource private ProjectOwnershipService ownershipService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @PostMapping("/list")
    public ResWebData<?> list() {
        return ResWebDataUtils.buildSuccess(ownershipService.dictionary());
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefPrimaryOrMaintainer)
    @PostMapping("/project/save")
    public ResWebData<?> saveProject(@Valid @RequestBody OwnershipConfigFO fo) {
        ownershipService.saveProject(fo);
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefPrimaryOrMaintainer)
    @PostMapping("/group/save")
    public ResWebData<?> saveGroup(@Valid @RequestBody OwnershipConfigFO fo) {
        ownershipService.saveGroup(fo);
        return ResWebDataUtils.buildSuccess();
    }
}
