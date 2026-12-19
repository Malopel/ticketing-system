
package accordion_symphonic.ticketing.payment.service;

import accordion_symphonic.ticketing.order.Order;
import accordion_symphonic.ticketing.order.OrderRepository;
import accordion_symphonic.ticketing.order.OrderStatus;
import accordion_symphonic.ticketing.order.PaymentMethod;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Slf4j
@Service
@ConditionalOnProperty(
        name = "ticketing.payment.provider",
        havingValue = "mollie"
)
public class MolliePaymentReconciliationService {

    private final OrderRepository orderRepository;
    private final MolliePaymentWebhookService webhookService;

    public MolliePaymentReconciliationService(
            OrderRepository orderRepository,
            MolliePaymentWebhookService webhookService
    ) {
        this.orderRepository = orderRepository;
        this.webhookService = webhookService;
    }

    @Scheduled(
            fixedDelay = 60000,
            initialDelay = 60000
    )
    public void reconcilePendingPayments() {

        var orders = orderRepository.findByStatusAndPaymentMethod(
                OrderStatus.PAYMENT_PENDING,
                PaymentMethod.MOLLIE
        );

        for (Order order : orders) {
            String paymentId = order.getProviderPaymentId();

            if (paymentId == null) {
                if (order.getPaymentExpiresAt() != null
                        && order.getPaymentExpiresAt()
                        .isBefore(LocalDateTime.now())) {
                    log.warn(
                            "Mollie payment requires manual reconciliation: {}",
                            order.getPublicId()
                    );
                }

                continue;
            }

            try {
                webhookService.processWebhook(paymentId);
            } catch (RuntimeException exception) {
                log.error(
                        "Could not reconcile Mollie payment: {}",
                        paymentId,
                        exception
                );
            }
        }
    }
}
