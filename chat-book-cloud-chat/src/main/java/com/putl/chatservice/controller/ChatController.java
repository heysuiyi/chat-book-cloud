package com.putl.chatservice.controller;

import com.putl.chatservice.service.MessageService;
import com.putl.chatservice.controller.vo.ConversationPreview;
import com.putl.chatservice.controller.vo.MessageVO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 聊天 Controller
 */
@RestController
@RequestMapping("/chat")
@RequiredArgsConstructor
@Tag(name = "聊天管理", description = "消息发送、历史查询、未读数统计")
public class ChatController {

    private final MessageService messageService;

    @GetMapping("/messages")
    @Operation(summary = "获取历史消息")
    public CommonResult<List<HistoryMessage>> getHistoryMessages(
            @RequestParam Integer targetUserId,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "50") Integer size,
            @RequestParam(required = false) Integer beforeId) {
        String userIdStr = UserContext.getUserId();
        Integer userId = userIdStr != null ? Integer.parseInt(userIdStr) : null;
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        if (targetUserId <= 0 || page < 1 || size < 1 || size > 100 || (beforeId != null && beforeId <= 0)) {
            return CommonResult.error(400, "聊天记录查询参数无效");
        }
        return CommonResult.success(messageService.getHistoryMessages(userId, targetUserId, page, size, beforeId)
                .stream().map(HistoryMessage::from).toList());
    }

    @GetMapping("/unread/count")
    @Operation(summary = "获取未读消息数")
    public CommonResult<Integer> getUnreadCount() {
        String userIdStr = UserContext.getUserId();
        Integer userId = userIdStr != null ? Integer.parseInt(userIdStr) : null;
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        Integer count = messageService.getUnreadCount(userId);
        return CommonResult.success(count);
    }

    @PutMapping("/messages/read")
    @Operation(summary = "标记消息已读")
    public CommonResult<Void> markAsRead(@RequestParam Integer targetUserId,
                                         @RequestParam(required = false) Integer throughId) {
        String userIdStr = UserContext.getUserId();
        Integer userId = userIdStr != null ? Integer.parseInt(userIdStr) : null;
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        if (targetUserId <= 0 || (throughId != null && throughId <= 0)) {
            return CommonResult.error(400, "消息已读参数无效");
        }
        messageService.markAsRead(userId, targetUserId, throughId);
        return CommonResult.success(null);
    }

    @PostMapping("/messages/previews")
    @Operation(summary = "批量查询当前用户的会话预览")
    public CommonResult<List<ConversationPreview>> getConversationPreviews(@RequestBody List<Integer> targetUserIds) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(401, "用户未登录");
        }
        return CommonResult.success(messageService.getConversationPreviews(Integer.parseInt(userId), targetUserIds));
    }

    public record HistoryMessage(Integer id, Integer senderId, String senderUsername, String senderPhoto,
                                 String content, LocalDateTime sentTime, String sender) {
        private static HistoryMessage from(MessageVO message) {
            return new HistoryMessage(message.getId(), message.getSenderId(), message.getSenderUsername(),
                    message.getSenderPhoto(), message.getContent(), message.getSentTime(), message.getSender());
        }
    }
}
