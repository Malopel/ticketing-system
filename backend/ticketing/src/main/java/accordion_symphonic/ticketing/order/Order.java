package accordion_symphonic.ticketing.order;

import accordion_symphonic.ticketing.concert.Concert;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Getter
@Entity
@Table(name = "orders")
public class Order {

    @Getter(AccessLevel.NONE)
    @OneToMany(
            mappedBy = "order",
            cascade = CascadeType.ALL,
            orphanRemoval = true
    )
    private final List<OrderItem> items = new ArrayList<>();

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "concert_id")
    private Concert concert;

    @Column(nullable = false)
    private String customerEmail;

    @Column(nullable = false, unique = true, length = 64)
    private String accessTokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Column(nullable = false)
    private BigDecimal totalAmount;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    private LocalDateTime paidAt;

    private LocalDateTime paymentExpiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method")
    private PaymentMethod paymentMethod;

    @Column(name = "provider_payment_id", unique = true, length = 255)
    private String providerPaymentId;

    @Column(name = "provider_checkout_url", length = 2048)
    private String providerCheckoutUrl;

    @Column(name = "public_id", nullable = false, unique = true, length = 20)
    private String publicId;

    protected Order() {
    }

    public Order(
            Concert concert,
            String customerEmail,
            String accessTokenHash,
            LocalDateTime createdAt,
            LocalDateTime expiresAt,
            String publicId
    ) {
        this.concert = concert;
        this.customerEmail = customerEmail;
        this.accessTokenHash = accessTokenHash;
        this.status = OrderStatus.RESERVED;
        this.totalAmount = BigDecimal.ZERO;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.paymentExpiresAt = null;
        this.publicId = publicId;
    }

    public static Order createPrintOrder(
            Concert concert,
            String accessTokenHash,
            String publicId
    ) {
        Order order = new Order(
                concert,
                "printed-tickets@internal",
                accessTokenHash,
                LocalDateTime.now(),
                LocalDateTime.now().plusYears(10),
                publicId
        );

        order.status = OrderStatus.PAID;
        order.paidAt = LocalDateTime.now();

        return order;
    }

    public void addItem(OrderItem item) {
        this.items.add(item);
        item.setOrder(this);
        recalculateTotalAmount();
    }

    public void markAsPaid() {
        if (this.status == OrderStatus.PAID) return;

        if (this.status != OrderStatus.PAYMENT_PENDING) {
            throw new IllegalStateException("Only payment-pending orders can be marked as paid.");
        }

        this.status = OrderStatus.PAID;
        this.paidAt = LocalDateTime.now();
    }

    public void markAsPaymentPending(
            PaymentMethod paymentMethod,
            LocalDateTime paymentExpiresAt
    ) {
        if (this.status == OrderStatus.PAYMENT_PENDING) {
            return;
        }

        if (this.status != OrderStatus.RESERVED) {
            throw new IllegalStateException(
                    "Only reserved orders can be marked as payment pending."
            );
        }

        this.paymentMethod = paymentMethod;
        this.paymentExpiresAt = paymentExpiresAt;
        this.status = OrderStatus.PAYMENT_PENDING;
    }

    public void attachProviderPayment(
            String providerPaymentId,
            String providerCheckoutUrl
    ) {
        if (this.status != OrderStatus.PAYMENT_PENDING
                || this.paymentMethod != PaymentMethod.MOLLIE) {
            throw new IllegalStateException(
                    "Order is not awaiting a Mollie payment."
            );
        }

        if (providerPaymentId == null
                || providerPaymentId.isBlank()
                || providerCheckoutUrl == null
                || providerCheckoutUrl.isBlank()) {
            throw new IllegalArgumentException(
                    "Payment ID and checkout URL must not be empty."
            );
        }

        if (this.providerPaymentId != null
                && !this.providerPaymentId.equals(providerPaymentId)) {
            throw new IllegalStateException(
                    "Order already has a different provider payment."
            );
        }

        this.providerPaymentId = providerPaymentId;
        this.providerCheckoutUrl = providerCheckoutUrl;
    }

    public void expire() {
        if (
                this.status == OrderStatus.RESERVED ||
                        this.status == OrderStatus.PAYMENT_PENDING
        ) {
            this.status = OrderStatus.EXPIRED;
        }
    }

    public void cancel() {
        if (this.status == OrderStatus.CANCELLED) return;

        if (this.status != OrderStatus.RESERVED) {
            throw new IllegalStateException("Only reserved orders can be cancelled.");
        }

        this.status = OrderStatus.CANCELLED;
    }

    private void recalculateTotalAmount() {
        this.totalAmount = items.stream()
                .map(OrderItem::getTotalPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public List<OrderItem> getItems() {
        return List.copyOf(items);
    }

    public boolean shouldExpire() {
        return this.status == OrderStatus.RESERVED
                && this.expiresAt.isBefore(LocalDateTime.now());
    }

    public boolean shouldExpirePayment() {
        return this.status == OrderStatus.PAYMENT_PENDING
                && this.paymentMethod != PaymentMethod.MOLLIE
                && this.paymentExpiresAt != null
                && this.paymentExpiresAt.isBefore(LocalDateTime.now());
    }
}
