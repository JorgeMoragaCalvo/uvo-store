package org.uvo.uvostore.service.shipping;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.shipping.DeliveryClosedDate;
import org.uvo.uvostore.repository.DeliveryClosedDateRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;

import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * V47. Los días en que la tienda no entrega ni atiende retiros (feriados, vacaciones). El checkout no los ofrece en ningún
 * método. Las órdenes que ya eligieron uno de esos días no cambian: el comerciante las ve filtrando por el día.
 */
@Service
public class DeliveryClosedDateService {

    private final DeliveryClosedDateRepository repository;
    private final DeliveryCalendar calendar;

    public DeliveryClosedDateService(DeliveryClosedDateRepository repository, DeliveryCalendar calendar) {
        this.repository = repository;
        this.calendar = calendar;
    }

    /** Desde hoy, en orden. Los pasados ya no cambian nada. */
    @Transactional(readOnly = true)
    public List<DeliveryClosedDateDto> upcoming() {
        return repository.findByStoreIdAndClosedOnGreaterThanEqualOrderByClosedOnAsc(TenantContext.requireStoreId(),
                        calendar.today()).stream()
                .map(DeliveryClosedDateService::toDto)
                .toList();
    }

    @Transactional
    public DeliveryClosedDateDto add(LocalDate date) {
        Long storeId = TenantContext.requireStoreId();
        if (date.isBefore(calendar.today())) {
            throw new BusinessException("Elige un día desde hoy en adelante.");
        }
        if (repository.existsByStoreIdAndClosedOn(storeId, date)) {
            throw new BusinessException("Ese día ya está cerrado.");
        }
        DeliveryClosedDate closed = new DeliveryClosedDate();
        closed.setStore(TenantContext.requireCurrent());
        closed.setClosedOn(date);
        return toDto(repository.save(closed));
    }

    @Transactional
    public void remove(Long id) {
        DeliveryClosedDate closed = repository.findByIdAndStoreId(id, TenantContext.requireStoreId())
                .orElseThrow(() -> new NoSuchElementException("Closed date " + id + " not found"));
        repository.delete(closed);
    }

    private static DeliveryClosedDateDto toDto(DeliveryClosedDate closed) {
        return new DeliveryClosedDateDto(closed.getId(), closed.getClosedOn());
    }
}
