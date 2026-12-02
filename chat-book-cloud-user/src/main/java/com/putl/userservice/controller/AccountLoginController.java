package com.putl.userservice.controller;

import com.putl.userservice.controller.dto.CaptchaLoginRequest;
import com.putl.userservice.controller.dto.PasswordLoginRequest;
import com.putl.userservice.controller.dto.RefreshRequest;
import com.putl.userservice.controller.dto.RegisterRequest;
import com.putl.userservice.projectobject.LoginVO;
import com.putl.userservice.service.AuthApplicationService;
import com.putl.userservice.service.AuthTokenService;
import com.putl.userservice.service.CaptchaService;
import com.putl.userservice.service.command.CaptchaLoginCommand;
import com.putl.userservice.service.command.PasswordLoginCommand;
import com.putl.userservice.service.command.RegisterCommand;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/user/account")
@RequiredArgsConstructor
public class AccountLoginController {
    private final AuthApplicationService authApplicationService;
    private final CaptchaService captchaService;
    private final AuthTokenService authTokenService;

    // 控制器只接收场景化请求，再转换成内部命令对象交给应用服务。
    @PostMapping({"/login", "/login/password"})
    public CommonResult<LoginVO> passwordLogin(@RequestBody PasswordLoginRequest request) {
        return CommonResult.success(authApplicationService.login(
                new PasswordLoginCommand(request.username(), request.email(), request.password())
        ));
    }

    @PostMapping("/login/captcha")
    public CommonResult<LoginVO> captchaLogin(@RequestBody CaptchaLoginRequest request) {
        return CommonResult.success(authApplicationService.login(
                new CaptchaLoginCommand(request.email(), request.captcha())
        ));
    }

    @PostMapping("/register")
    public CommonResult<LoginVO> register(@RequestBody RegisterRequest request) {
        return CommonResult.success(authApplicationService.login(
                new RegisterCommand(request.email(), request.username(), request.password(), request.captcha())
        ));
    }

    @GetMapping("/captcha")
    public CommonResult<String> captcha(@RequestParam String email) {
        captchaService.sendCaptcha(email);
        return CommonResult.success("验证码已发送");
    }

    @PostMapping("/refresh")
    public CommonResult<LoginVO> refresh(@RequestBody RefreshRequest request) {
        return CommonResult.success(authTokenService.refresh(request.getRefreshToken()));
    }

    @PostMapping("/logout")
    public CommonResult<Void> logout(@RequestBody RefreshRequest request) {
        authTokenService.revoke(request.getRefreshToken());
        return CommonResult.success();
    }
}
