package com.putl.agentservice.api.http;

import com.putl.agentservice.workspace.WritingPermissions;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/writing-permissions")
public record WritingPermissionsController(WritingPermissions permissions) {
    public record Selection(String approvalMode) {}

    @GetMapping
    public ResponseEntity<CommonResult<Selection>> read() {
        var selection = new Selection(permissions.current(UserContext.getUserId()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResult.success(selection));
    }

    @PutMapping
    public CommonResult<Selection> update(@RequestBody Selection selection) {
        permissions.select(UserContext.getUserId(), selection.approvalMode());
        return CommonResult.success(selection);
    }
}
