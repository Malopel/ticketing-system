package accordion_symphonic.ticketing.payment.service;

import accordion_symphonic.ticketing.concert.ConcertStatus;
import accordion_symphonic.ticketing.order.Order;
import accordion_symphonic.ticketing.order.OrderRepository;
import accordion_symphonic.ticketing.order.OrderStatus;
import accordion_symphonic.ticketing.order.PaymentMethod;
import accordion_symphonic.ticketing.order.dto.OrderProperties;
import accordion_symphonic.ticketing.order.exception.OrderNotFoundException;
import accordion_symphonic.ticketing.order.service.OrderAccessTokenService;
import accordion_symphonic.ticketing.payment.PaymentProvider;
import accordion_symphonic.ticketing.payment.PaymentSession;
import accordion_symphonic.ticketing.payment.exception.OrderCannotBePaidException;
import accordion_symphonic.ticketing.ticketcategory.TicketCategoryRepository;

import org.springframework.stereotype.Service;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

@Service
public class PaymentService {

    private final OrderRepository orderRepository;
    private final OrderAccessTokenService orderAccessTokenService;

    private final TicketCategoryRepository ticketCategoryRepository;

    private final PaymentProvider paymentProvider;
    private final OrderProperties orderProperties;

    private final TransactionTemplate transactionTemplate;

    public PaymentService(
            OrderRepository orderRepository,
            OrderAccessTokenService orderAccessTokenService,
            TicketCategoryRepository ticketCategoryRepository,
            PaymentProvider paymentProvider,
            OrderProperties orderProperties,
            PlatformTransactionManager transactionManager
    ) {
        this.orderRepository = orderRepository;
        this.orderAccessTokenService = orderAccessTokenService;
        this.ticketCategoryRepository = ticketCategoryRepository;
        this.paymentProvider = paymentProvider;
        this.orderProperties = orderProperties;
        this.transactionTemplate =
                new TransactionTemplate(transactionManager);
    }

    @Transactional(propagation = Propagation.NEVER)
    public PaymentSession createPayment(
            Long concertId,
            Long orderId,
            String accessToken
    ) {
        // Transaktion 1: Zahlung vorbereiten
        Order order = transactionTemplate.execute(status ->
                preparePayment(concertId, orderId, accessToken)
        );

        if (order == null) {
            throw new OrderCannotBePaidException(orderId);
        }

        // Bereits vorhandene Zahlung wiederverwenden
        if (order.getProviderPaymentId() != null) {
            return new PaymentSession(
                    order.getProviderPaymentId(),
                    order.getProviderCheckoutUrl()
            );
        }

        // Außerhalb der Datenbanktransaktion
        PaymentSession session =
                paymentProvider.createPayment(order);

        // Transaktion 2: Zahlungsinformationen speichern
        transactionTemplate.executeWithoutResult(status -> {
            Order lockedOrder = orderRepository
                    .findByIdAndConcertIdForUpdate(orderId, concertId)
                    .orElseThrow(() ->
                            new OrderNotFoundException(orderId)
                    );

            lockedOrder.attachProviderPayment(
                    session.providerPaymentId(),
                    session.checkoutUrl()
            );
        });

        return session;
    }

    private Order preparePayment(
            Long concertId,
            Long orderId,
            String accessToken
    ) {
        Order order = orderRepository
                .findByIdAndConcertIdForUpdate(orderId, concertId)
                .orElseThrow(() ->
                        new OrderNotFoundException(orderId)
                );

        boolean hasAccess = orderAccessTokenService.matches(
                accessToken,
                order.getAccessTokenHash()
        );

        if (!hasAccess) {
            throw new OrderNotFoundException(orderId);
        }

        if (order.shouldExpire()) {
            order.expire();
            return null;
        }

        if (order.getStatus() == OrderStatus.PAYMENT_PENDING
                && order.getPaymentMethod() == PaymentMethod.MOLLIE) {

            if (order.getConcert().getStatus() != ConcertStatus.PUBLISHED
                    || order.getProviderPaymentId() == null
                    || order.getProviderCheckoutUrl() == null) {
                throw new OrderCannotBePaidException(orderId);
            }

            return order;
        }

        if (order.getStatus() != OrderStatus.RESERVED) {
            throw new OrderCannotBePaidException(orderId);
        }

        if (order.getConcert().getStatus() != ConcertStatus.PUBLISHED) {
            throw new OrderCannotBePaidException(orderId);
        }

        lockTicketCategories(order, concertId);

        if (order.shouldExpire()) {
            order.expire();
            return null;
        }

        order.markAsPaymentPending(
                PaymentMethod.MOLLIE,
                LocalDateTime.now().plus(
                        orderProperties.paymentDuration()
                )
        );

        return order;
    }

    private void lockTicketCategories(Order order, Long concertId) {
        var categoryIds = order.getItems().stream()
                .map(item -> item.getTicketCategory().getId())
                .distinct()
                .sorted()
                .toList();

        for (Long categoryId : categoryIds) {
            ticketCategoryRepository
                    .findByIdAndConcertIdForUpdate(
                            categoryId,
                            concertId
                    )
                    .orElseThrow(() ->
                            new OrderCannotBePaidException(order.getId())
                    );
        }
    }
}