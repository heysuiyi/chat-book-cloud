package fun.amireux.chat.book.framework.common.pojo;

import java.util.List;
import java.util.UUID;

public final class AdminAudit {
    public static final String PATH = "/user/internal/admin-audit";
    public static final String SIGNATURE = "X-Audit-Signature";

    private AdminAudit() {}

    public enum Result { SUCCESS, DENIED, FAILED, UNKNOWN }

    public record Target(Integer id, String key) {}

    public record Start(UUID requestId, int operatorId, String operatorName, String ip,
                        String action, String targetType, List<Target> targets) {}

    public record Finish(UUID requestId, Result result, Integer resultCode, Integer createdTargetId) {}

    public static String signedPayload(String stage, String payload) {
        return "admin-audit:" + stage + ":" + payload;
    }
}
