package com.putl.agentservice.controller;

import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.operations.ModelUsageMetrics;
import com.sun.management.OperatingSystemMXBean;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.lang.management.ManagementFactory;
import java.time.Instant;

@RestController
@RequestMapping("/agent/admin/operations")
@RequireAdmin
@Validated
@RequiredArgsConstructor
public class AgentOperationsController {
    private final ModelCallScheduler scheduler;
    private final ModelUsageMetrics usage;
    private final JwtUtil jwt;

    @GetMapping("/runtime")
    public CommonResult<Snapshot> runtime(HttpServletRequest caller) {
        AgentAdminAccess.requireActor(caller, jwt);
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        var system = ManagementFactory.getOperatingSystemMXBean();
        double cpu = system instanceof OperatingSystemMXBean bean ? bean.getProcessCpuLoad() : -1;
        var runtime = ManagementFactory.getRuntimeMXBean();
        return CommonResult.success(new Snapshot(Instant.now(), runtime.getUptime() / 1000,
                cpu >= 0 ? cpu : null, heap.getUsed(), heap.getMax() > 0 ? heap.getMax() : null, scheduler.capacity()));
    }

    @GetMapping("/model-usage")
    public CommonResult<ModelUsageMetrics.Summary> modelUsage(
            @RequestParam(defaultValue = "7") @Min(1) @Max(30) int days, HttpServletRequest caller) {
        AgentAdminAccess.requireActor(caller, jwt);
        return CommonResult.success(usage.stats(days));
    }

    @GetMapping("/model-usage/breakdown")
    public CommonResult<ModelUsageMetrics.Breakdown> modelUsageBreakdown(
            @RequestParam(defaultValue = "7") @Min(1) @Max(30) int days,
            @RequestParam(defaultValue = "false") boolean hourly, HttpServletRequest caller) {
        AgentAdminAccess.requireActor(caller, jwt);
        return CommonResult.success(usage.breakdown(days, hourly));
    }

    public record Snapshot(Instant sampledAt, long uptimeSeconds, Double processCpuLoad, long heapUsedBytes,
                           Long heapMaxBytes, ModelCallScheduler.Capacity dispatch) {}
}
