package com.putl.agentservice.configuration.channel;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

public final class ChannelManagementCommands {
    private ChannelManagementCommands() {}

    public record Revision(long revision) {}
    public record Availability(long revision, Boolean enabled, Defaults replacement) {
        public Availability {
            if (enabled == null) throw new IllegalArgumentException("请提供启用状态");
        }
    }
    public record ChannelEdit(long revision, String providerId, String code, String name, String endpointRef, String baseUrl,
                              @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String apiKey, boolean clearApiKey) {
        public ChannelEdit {
            if (endpointRef == null) endpointRef = ChannelCredentials.PROVIDER_DEFAULT;
            if (baseUrl != null) baseUrl = baseUrl.strip();
        }

        @Override public String toString() {
            return "ChannelEdit[revision=" + revision + ", providerId=" + providerId + ", code=" + code + "]";
        }
    }
    public record ModelEdit(long revision, String providerId, String modelKey, String displayName,
                            Long preferredChannelId) {}
    public record ContextWindowEdit(long revision, String upstreamModelId, Integer contextWindowTokens) {}
    public record BindingEdit(long revision, long modelId, String upstreamModelId, Boolean enabled) {
        public BindingEdit {
            if (enabled == null) throw new IllegalArgumentException("请提供绑定启用状态");
        }
    }
    public record Defaults(long revision, String defaultProviderId, String providerId, Map<String, Long> models) {}
}
