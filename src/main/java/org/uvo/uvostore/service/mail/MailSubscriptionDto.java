package org.uvo.uvostore.service.mail;

import org.uvo.uvostore.entity.mail.StoreMailSubscription;
import org.uvo.uvostore.entity.mail.enums.MailSubscriptionStatus;

import java.math.BigDecimal;
import java.time.Instant;

/** V56. Un plan contratado, con el precio y la cuota del momento en que se contrató. */
public record MailSubscriptionDto(Long id, Long storeId, Long planId, String planName, int monthlyQuota,
                                  BigDecimal monthlyPrice, MailSubscriptionStatus status, Instant startedAt,
                                  Instant cancelledAt, Instant endsAt) {

    public static MailSubscriptionDto of(StoreMailSubscription s) {
        return new MailSubscriptionDto(s.getId(), s.getStoreId(), s.getPlanId(), s.getPlanName(),
                s.getMonthlyQuota(), s.getMonthlyPrice(), s.getStatus(), s.getStartedAt(), s.getCancelledAt(),
                s.getEndsAt());
    }
}
