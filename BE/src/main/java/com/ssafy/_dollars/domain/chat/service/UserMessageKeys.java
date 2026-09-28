package com.ssafy._dollars.domain.chat.service;

import java.util.UUID;

/**
 * messages.business_key for user messages sent with a client message id.
 *
 * <p>The unique index on business_key is global and shared with AI replies and order
 * notifications, so user keys carry their own prefix and the user id: two users that
 * happen to send the same UUID never collide.
 */
public final class UserMessageKeys {

    static final String PREFIX = "USER:";

    private UserMessageKeys() {
    }

    public static String of(Long userId, UUID clientMessageId) {
        return PREFIX + userId + ":" + clientMessageId;
    }

    /** The client message id of a user message key, or null for any other key. */
    public static UUID clientMessageId(String businessKey) {
        if (businessKey == null || !businessKey.startsWith(PREFIX)) {
            return null;
        }
        int separator = businessKey.lastIndexOf(':');
        try {
            return UUID.fromString(businessKey.substring(separator + 1));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
