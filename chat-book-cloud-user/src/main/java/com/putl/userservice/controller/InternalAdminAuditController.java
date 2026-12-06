package com.putl.userservice.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.userservice.mapper.AdminOperationLogMapper;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;

@RestController
@RequestMapping(AdminAudit.PATH)
public class InternalAdminAuditController {
    private static final int INSERT_BATCH_SIZE = 100;
    private final AdminOperationLogMapper mapper;
    private final ObjectMapper json;
    private final String secret;

    public InternalAdminAuditController(AdminOperationLogMapper mapper, ObjectMapper json,
            @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}") String secret) {
        this.mapper = mapper;
        this.json = json;
        this.secret = secret;
    }

    @PostMapping("/start")
    @Transactional
    public ResponseEntity<Void> start(@RequestHeader(name = AdminAudit.SIGNATURE, required = false) String signature,
                                      @RequestBody String payload) throws JsonProcessingException {
        if (!valid("start", payload, signature)) return ResponseEntity.status(403).build();
        var event = json.readValue(payload, AdminAudit.Start.class);
        var createdAt = LocalDateTime.now();
        for (int offset = 0; offset < event.targets().size(); offset += INSERT_BATCH_SIZE) {
            int end = Math.min(offset + INSERT_BATCH_SIZE, event.targets().size());
            mapper.startAudit(event.requestId().toString(), event, createdAt, offset, event.targets().subList(offset, end));
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/finish")
    public ResponseEntity<Void> finish(@RequestHeader(name = AdminAudit.SIGNATURE, required = false) String signature,
                                       @RequestBody String payload) throws JsonProcessingException {
        if (!valid("finish", payload, signature)) return ResponseEntity.status(403).build();
        var event = json.readValue(payload, AdminAudit.Finish.class);
        mapper.finishAudit(event.requestId().toString(), event);
        return ResponseEntity.noContent().build();
    }

    private boolean valid(String stage, String payload, String signature) {
        if (signature == null) return false;
        String expected = InternalTokenUtil.generateSignature(AdminAudit.signedPayload(stage, payload), secret);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }
}
