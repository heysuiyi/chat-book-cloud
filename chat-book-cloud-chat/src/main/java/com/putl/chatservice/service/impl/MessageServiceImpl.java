package com.putl.chatservice.service.impl;

import com.putl.chatservice.entity.MessageDO;
import com.putl.chatservice.mapper.MessageMapper;
import com.putl.chatservice.service.MessageService;
import com.putl.chatservice.controller.vo.ConversationPreview;
import com.putl.chatservice.controller.vo.MessageVO;
import com.putl.userservice.api.UserClient;
import feign.FeignException;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 消息服务实现类
 */
@Service
@RequiredArgsConstructor
public class MessageServiceImpl implements MessageService {

    private final MessageMapper messageMapper;
    private final UserClient userClient;

    @Override
    public MessageVO sendMessage(Integer senderId, Integer receiverId, String content, String msgType) {
        if (senderId == null || receiverId == null || receiverId <= 0 || senderId.equals(receiverId)) {
            throw new IllegalArgumentException("请选择有效的聊天对象");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("消息内容不能为空");
        }
        String text = content.strip();
        if (text.length() > 500) {
            throw new IllegalArgumentException("消息内容不能超过 500 字符");
        }
        String type = msgType == null || msgType.isBlank() ? "TEXT" : msgType.strip().toUpperCase(Locale.ROOT);
        if (!List.of("TEXT", "IMAGE", "FILE").contains(type)) {
            throw new IllegalArgumentException("不支持该消息类型");
        }
        requireFriend(receiverId);

        MessageDO message = new MessageDO();
        message.setSenderId(senderId);
        message.setReceiverId(receiverId);
        message.setContent(text);
        message.setMsgType(type);
        message.setStatus(1); // 未读
        message.setSentTime(LocalDateTime.now());

        messageMapper.insert(message);

        return convertToVO(message, senderId);
    }

    private void requireFriend(Integer receiverId) {
        CommonResult<Integer> relation;
        try {
            relation = userClient.getFriendRelation(receiverId);
        } catch (FeignException e) {
            throw new IllegalStateException("暂时无法验证好友关系，请稍后重试", e);
        }
        if (relation == null || relation.isError() || relation.getData() == null) {
            throw new IllegalStateException("暂时无法验证好友关系，请稍后重试");
        }
        if (relation.getData() != UserClient.MUTUAL_FOLLOW) {
            throw new IllegalArgumentException("只有互相关注的好友才能发送私信");
        }
    }

    @Override
    public List<MessageVO> getHistoryMessages(Integer userId, Integer targetUserId, int page, int size, Integer beforeId) {
        long offset = beforeId == null ? (page - 1L) * size : 0;
        List<MessageDO> messages = messageMapper.selectHistoryMessages(userId, targetUserId, size, offset, beforeId);

        List<MessageVO> voList = new ArrayList<>();
        for (MessageDO message : messages) {
            voList.add(convertToVO(message, userId));
        }
        return voList;
    }

    @Override
    public Integer getUnreadCount(Integer userId) {
        return messageMapper.countUnreadMessages(userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markAsRead(Integer userId, Integer targetUserId, Integer throughId) {
        messageMapper.markMessagesAsRead(userId, targetUserId, throughId);
    }

    @Override
    public List<ConversationPreview> getConversationPreviews(Integer userId, List<Integer> targetUserIds) {
        List<Integer> targets = targetUserIds.stream()
                .filter(target -> target != null && target > 0 && !target.equals(userId))
                .distinct()
                .toList();
        if (targets.isEmpty()) {
            return List.of();
        }
        return messageMapper.selectConversationPreviews(userId, targets);
    }

    /**
     * 转换为 VO
     */
    private MessageVO convertToVO(MessageDO message, Integer currentUserId) {
        MessageVO vo = new MessageVO();
        vo.setId(message.getId());
        vo.setSenderId(message.getSenderId());
        vo.setReceiverId(message.getReceiverId());
        vo.setContent(message.getContent());
        vo.setMsgType(message.getMsgType());
        vo.setStatus(message.getStatus());
        vo.setSentTime(message.getSentTime());

        // 判断是自己发送的还是对方发送的
        if (message.getSenderId().equals(currentUserId)) {
            vo.setSender("self");
        } else {
            vo.setSender("other");
        }
        return vo;
    }
}
