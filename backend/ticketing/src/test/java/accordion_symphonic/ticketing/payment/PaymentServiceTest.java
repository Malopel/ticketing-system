package accordion_symphonic.ticketing.payment;

import accordion_symphonic.ticketing.concert.Concert;
import accordion_symphonic.ticketing.concert.ConcertStatus;
import accordion_symphonic.ticketing.order.Order;
import accordion_symphonic.ticketing.order.OrderRepository;
import accordion_symphonic.ticketing.order.OrderStatus;
import accordion_symphonic.ticketing.order.PaymentMethod;
import accordion_symphonic.ticketing.order.dto.OrderProperties;
import accordion_symphonic.ticketing.order.exception.OrderNotFoundException;
import accordion_symphonic.ticketing.order.service.OrderAccessTokenService;
import accordion_symphonic.ticketing.payment.exception.OrderCannotBePaidException;
import accordion_symphonic.ticketing.payment.service.PaymentService;
import accordion_symphonic.ticketing.ticketcategory.TicketCategoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderAccessTokenService orderAccessTokenService;

    @Mock
    private TicketCategoryRepository ticketCategoryRepository;

    @Mock
    private PaymentProvider paymentProvider;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private Order order;

    private PaymentService paymentService;

    @Mock
    private Concert concert;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any()))
                .thenAnswer(invocation ->
                        new SimpleTransactionStatus()
                );

        paymentService = new PaymentService(
                orderRepository,
                orderAccessTokenService,
                ticketCategoryRepository,
                paymentProvider,
                new OrderProperties(
                        Duration.ofMinutes(30),
                        10,
                        Duration.ofMinutes(20)
                ),
                transactionManager
        );
    }

    @Test
    void createPaymentCreatesPaymentSessionForReservedOrder() {
        Long concertId = 1L;
        Long orderId = 2L;

        String accessToken = "access-token";
        String accessTokenHash = "access-token-hash";

        PaymentSession expectedSession = new PaymentSession(
                "provider-payment-123",
                "http://localhost:5173/fake-payment/provider-payment-123"
        );

        when(orderRepository.findByIdAndConcertIdForUpdate(
                orderId,
                concertId
        )).thenReturn(Optional.of(order));

        when(order.getAccessTokenHash())
                .thenReturn(accessTokenHash);

        when(orderAccessTokenService.matches(
                accessToken,
                accessTokenHash
        )).thenReturn(true);

        when(order.shouldExpire())
                .thenReturn(false);

        when(order.getStatus())
                .thenReturn(OrderStatus.RESERVED);

        when(order.getConcert())
                .thenReturn(concert);

        when(concert.getStatus())
                .thenReturn(ConcertStatus.PUBLISHED);

        when(paymentProvider.createPayment(order))
                .thenReturn(expectedSession);

        PaymentSession result = paymentService.createPayment(
                concertId,
                orderId,
                accessToken
        );

        assertEquals(expectedSession, result);

        verify(order).markAsPaymentPending(
                eq(PaymentMethod.MOLLIE),
                any(LocalDateTime.class)
        );

        verify(paymentProvider).createPayment(order);

        verify(order).attachProviderPayment(
                expectedSession.providerPaymentId(),
                expectedSession.checkoutUrl()
        );
    }

    @Test
    void createPaymentRejectsWrongAccessToken() {
        Long concertId = 1L;
        Long orderId = 2L;

        when(orderRepository.findByIdAndConcertIdForUpdate(
                orderId,
                concertId
        )).thenReturn(Optional.of(order));

        when(order.getAccessTokenHash())
                .thenReturn("access-token-hash");

        when(orderAccessTokenService.matches(
                "wrong-token",
                "access-token-hash"
        )).thenReturn(false);

        assertThrows(
                OrderNotFoundException.class,
                () -> paymentService.createPayment(
                        concertId,
                        orderId,
                        "wrong-token"
                )
        );

        verifyNoInteractions(paymentProvider);

        verify(order, never()).markAsPaymentPending(
                eq(PaymentMethod.MOLLIE),
                any()
        );
    }

    @Test
    void createPaymentRejectsPaidOrder() {
        Long concertId = 1L;
        Long orderId = 2L;

        String accessToken = "access-token";
        String accessTokenHash = "access-token-hash";

        when(orderRepository.findByIdAndConcertIdForUpdate(
                orderId,
                concertId
        )).thenReturn(Optional.of(order));

        when(order.getAccessTokenHash())
                .thenReturn(accessTokenHash);

        when(orderAccessTokenService.matches(
                accessToken,
                accessTokenHash
        )).thenReturn(true);

        when(order.shouldExpire())
                .thenReturn(false);

        when(order.getStatus())
                .thenReturn(OrderStatus.PAID);

        assertThrows(
                OrderCannotBePaidException.class,
                () -> paymentService.createPayment(
                        concertId,
                        orderId,
                        accessToken
                )
        );

        verifyNoInteractions(paymentProvider);

        verify(order, never()).markAsPaymentPending(
                eq(PaymentMethod.MOLLIE),
                any()
        );
    }

    @Test
    void createPaymentExpiresExpiredOrder() {
        Long concertId = 1L;
        Long orderId = 2L;

        String accessToken = "access-token";
        String accessTokenHash = "access-token-hash";

        when(orderRepository.findByIdAndConcertIdForUpdate(
                orderId,
                concertId
        )).thenReturn(Optional.of(order));

        when(order.getAccessTokenHash())
                .thenReturn(accessTokenHash);

        when(orderAccessTokenService.matches(
                accessToken,
                accessTokenHash
        )).thenReturn(true);

        when(order.shouldExpire())
                .thenReturn(true);

        assertThrows(
                OrderCannotBePaidException.class,
                () -> paymentService.createPayment(
                        concertId,
                        orderId,
                        accessToken
                )
        );

        verify(order).expire();

        verify(order, never()).markAsPaymentPending(
                eq(PaymentMethod.MOLLIE),
                any()
        );

        verifyNoInteractions(paymentProvider);
    }

    @Test
    void createPaymentRejectsCancelledConcert() {
        Long concertId = 1L;
        Long orderId = 2L;

        String accessToken = "access-token";
        String accessTokenHash = "access-token-hash";

        when(orderRepository.findByIdAndConcertIdForUpdate(
                orderId,
                concertId
        )).thenReturn(Optional.of(order));

        when(order.getAccessTokenHash())
                .thenReturn(accessTokenHash);

        when(orderAccessTokenService.matches(
                accessToken,
                accessTokenHash
        )).thenReturn(true);

        when(order.shouldExpire())
                .thenReturn(false);

        when(order.getStatus())
                .thenReturn(OrderStatus.RESERVED);

        when(order.getConcert())
                .thenReturn(concert);

        when(concert.getStatus())
                .thenReturn(ConcertStatus.CANCELLED);

        assertThrows(
                OrderCannotBePaidException.class,
                () -> paymentService.createPayment(
                        concertId,
                        orderId,
                        accessToken
                )
        );

        verify(order, never())
                .markAsPaymentPending(
                        eq(PaymentMethod.MOLLIE),
                        any()
                );

        verifyNoInteractions(paymentProvider);
    }

    @Test
    void createPaymentReusesExistingMollieSession() {
        when(orderRepository.findByIdAndConcertIdForUpdate(2L, 1L))
                .thenReturn(Optional.of(order));

        when(order.getAccessTokenHash())
                .thenReturn("access-token-hash");

        when(orderAccessTokenService.matches(
                "access-token",
                "access-token-hash"
        )).thenReturn(true);

        when(order.getStatus())
                .thenReturn(OrderStatus.PAYMENT_PENDING);

        when(order.getPaymentMethod())
                .thenReturn(PaymentMethod.MOLLIE);

        when(order.getConcert())
                .thenReturn(concert);

        when(concert.getStatus())
                .thenReturn(ConcertStatus.PUBLISHED);

        when(order.getProviderPaymentId())
                .thenReturn("tr_123");

        when(order.getProviderCheckoutUrl())
                .thenReturn("https://checkout.example.com/123");

        PaymentSession result = paymentService.createPayment(
                1L,
                2L,
                "access-token"
        );

        assertEquals("tr_123", result.providerPaymentId());

        assertEquals(
                "https://checkout.example.com/123",
                result.checkoutUrl()
        );

        verifyNoInteractions(paymentProvider);
    }
}