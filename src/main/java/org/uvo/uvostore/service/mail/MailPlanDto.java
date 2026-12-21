package org.uvo.uvostore.service.mail;

import org.uvo.uvostore.entity.mail.MailPlan;

import java.math.BigDecimal;

/** V56. Un plan del servicio de correo de la plataforma. */
public record MailPlanDto(Long id, String code, String name, int monthlyQuota, BigDecimal monthlyPrice,
                          boolean active) {

    public static MailPlanDto of(MailPlan plan) {
        return new MailPlanDto(plan.getId(), plan.getCode(), plan.getName(), plan.getMonthlyQuota(),
                plan.getMonthlyPrice(), plan.isActive());
    }
}
