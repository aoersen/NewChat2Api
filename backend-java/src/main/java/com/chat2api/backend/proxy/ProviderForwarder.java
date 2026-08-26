package com.chat2api.backend.proxy;

import com.chat2api.backend.domain.AccountEntity;
import com.chat2api.backend.domain.ProviderEntity;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

public interface ProviderForwarder {
    boolean supports(String vendor);
    ForwardResult forward(ProviderEntity provider, AccountEntity account, Map<String, String> credentials, Map<String, Object> request, String actualModel);

    /**
     * Whether this forwarder can handle the given model name (e.g. alias resolution).
     * Used by the load balancer to determine if a provider+forwarder supports a model.
     */
    default boolean supportsModel(String vendor, String model) {
        return false;
    }

    default void forwardStreaming(ProviderEntity provider, AccountEntity account,
                                  Map<String, String> credentials, Map<String, Object> request,
                                  String actualModel, SseStreamWriter writer, Consumer<String> onComplete) throws Exception {
        Map<String, Object> nonStreamRequest = new LinkedHashMap<>(request);
        nonStreamRequest.put("stream", false);
        ForwardResult result = forward(provider, account, credentials, nonStreamRequest, actualModel);
        if (!result.success()) {
            writer.writeErrorAndDone(result.errorMessage());
            return;
        }
        String body = result.body() == null ? "" : result.body();
        writer.writeRaw(OpenAiStreamFormat.toStream(body, actualModel));
        onComplete.accept(body);
    }
}
