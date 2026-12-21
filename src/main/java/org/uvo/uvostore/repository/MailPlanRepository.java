package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.uvo.uvostore.entity.mail.MailPlan;

import java.util.List;
import java.util.Optional;

/** V56. Los planes son de la plataforma: no tienen tienda. */
public interface MailPlanRepository extends JpaRepository<MailPlan, Long> {

    List<MailPlan> findAllByOrderByMonthlyPriceAscIdAsc();

    List<MailPlan> findByActiveTrueOrderByMonthlyPriceAscIdAsc();

    Optional<MailPlan> findByCode(String code);
}
