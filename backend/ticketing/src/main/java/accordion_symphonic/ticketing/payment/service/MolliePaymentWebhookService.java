package accordion_symphonic.ticketing.payment.service;

import accordion_symphonic.ticketing.mollie.MollieRoutingService;
import accordion_symphonic.ticketing.order.Order;
import accordion_symphonic.ticketing.order.OrderRepository;
import accordion_symphonic.ticketing.order.OrderStatus;
import accordion_symphonic.ticketing.order.PaymentMethod;
import accordion_symphonic.ticketing.order.exception.OrderNotFoundException;
import accordion_symphonic.ticketing.payment.PaymentEvent;
import accordion_symphonic.ticketing.payment.PaymentEventRepository;
import accordion_symphonic.ticketing.payment.PaymentStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

@Service
@ConditionalOnProperty(
        name = "ticketing.payment.provider",
        havingValue = "mollie"
)
public class MolliePaymentWebhookService {

    private final RestClient restClient;
    private final OrderRepository orderRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final PaymentCompletionService paymentCompletionService;

    private final Optional<MollieRoutingService> routingService;

    public MolliePaymentWebhookService(
            @Value("${mollie.api-key}") String apiKey,
            OrderRepository orderRepository,
            PaymentEventRepository paymentEventRepository,
            PaymentCompletionService paymentCompletionService,
            Optional<MollieRoutingService> routingService
    ) {
        this.orderRepository = orderRepository;
        this.paymentEventRepository = paymentEventRepository;
        this.paymentCompletionService = paymentCompletionService;

        this.restClient = RestClient.builder()
                .baseUrl("https://api.mollie.com/v2")
                .defaultHeader(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer " + apiKey
                )
                .defaultHeader(
                        HttpHeaders.ACCEPT,
                        MediaType.APPLICATION_JSON_VALUE
                )
                .build();

        this.routingService = routingService;
    }

    @Transactional
    public void processWebhook(String paymentId) {
        MolliePaymentResponse payment = restClient.get()
                .uri("/payments/{id}", paymentId)
                .retrieve()
                .body(MolliePaymentResponse.class);

        if (payment == null) {
            throw new IllegalStateException(
                    "Mollie payment response was empty"
            );
        }

        if (!paymentId.equals(payment.id())) {
            throw new IllegalStateException(
                    "Mollie payment ID does not match webhook payment ID"
            );
        }

        boolean paid = "paid".equals(payment.status());

        boolean unsuccessful =
                "failed".equals(payment.status())
                        || "canceled".equals(payment.status())
                        || "expired".equals(payment.status());

        if (!paid && !unsuccessful) {
            return;
        }
        if (payment.metadata() == null
                || payment.metadata().orderId() == null) {
            throw new IllegalStateException(
                    "Mollie payment has no orderId metadata"
            );
        }

        if (payment.amount() == null) {
            throw new IllegalStateException(
                    "Mollie payment has no amount"
            );
        }

        Long orderId = payment.metadata().orderId();

        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(
                        () -> new OrderNotFoundException(orderId)
                );

        if (!"EUR".equals(payment.amount().currency())) {
            throw new IllegalStateException(
                    "Unexpected Mollie payment currency: "
                            + payment.amount().currency()
            );
        }

        BigDecimal paidAmount =
                new BigDecimal(payment.amount().value());

        BigDecimal expectedAmount =
                order.getTotalAmount();

        if (paidAmount.compareTo(expectedAmount) != 0) {
            throw new IllegalStateException(
                    "Mollie payment amount does not match order amount"
            );
        }

        if (order.getPaymentMethod() != PaymentMethod.MOLLIE) {
            throw new IllegalStateException(
                    "Order is not a Mollie order."
            );
        }

        if (!paymentId.equals(order.getProviderPaymentId())) {
            throw new IllegalStateException(
                    "Mollie payment does not match order " + orderId
            );
        }

        if (unsuccessful) {
            if (order.getStatus() == OrderStatus.PAYMENT_PENDING) {
                order.expire();
            }

            return;
        }

        String eventId = "mollie:" + payment.id();

        if (paymentEventRepository.existsByEventId(eventId)) {
            return;
        }

        if (order.getStatus() != OrderStatus.PAYMENT_PENDING) {
            throw new IllegalStateException(
                    "Unexpected order status for paid Mollie payment: "
                            + orderId
                            + " - "
                            + order.getStatus()
            );
        }

        Order paidOrder =
                paymentCompletionService.completePayment(orderId);

        routingService.ifPresent(service ->
                service.routePayment50_50(
                        payment.id(),
                        paidOrder.getTotalAmount()
                )
        );

        LocalDateTime now = LocalDateTime.now();

        PaymentEvent paymentEvent = new PaymentEvent(
                eventId,
                paidOrder,
                PaymentStatus.PAID,
                now,
                now
        );

        paymentEventRepository.save(paymentEvent);
    }

    private record MolliePaymentResponse(
            String id,
            String status,
            MollieAmount amount,
            MollieMetadata metadata
    ) {
    }

    private record MollieAmount(
            String currency,
            String value
    ) {
    }

    private record MollieMetadata(
            Long orderId,
            String publicId
    ) {
    }
}