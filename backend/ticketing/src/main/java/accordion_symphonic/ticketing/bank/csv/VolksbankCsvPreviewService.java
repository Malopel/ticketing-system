
package accordion_symphonic.ticketing.bank.csv;

import accordion_symphonic.ticketing.bank.dto.BankTransferProperties;
import accordion_symphonic.ticketing.concert.ConcertStatus;
import accordion_symphonic.ticketing.order.Order;
import accordion_symphonic.ticketing.order.OrderRepository;
import accordion_symphonic.ticketing.order.OrderStatus;
import accordion_symphonic.ticketing.order.PaymentMethod;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static accordion_symphonic.ticketing.bank.csv.CsvPreviewResult.Status.*;

@Service
public class VolksbankCsvPreviewService {

    private final OrderRepository orderRepository;
    private final BankTransferProperties bankProperties;

    private final VolksbankCsvParser csvParser;

    public VolksbankCsvPreviewService(
            OrderRepository orderRepository,
            BankTransferProperties bankProperties,
            VolksbankCsvParser csvParser
    ) {
        this.orderRepository = orderRepository;
        this.bankProperties = bankProperties;
        this.csvParser = csvParser;
    }

    @Transactional(readOnly = true)
    public CsvPreviewResult preview(byte[] bytes) {
        if (bankProperties.iban() == null ||
                bankProperties.iban().isBlank()) {
            throw new IllegalStateException(
                    "Vereinskonto ist nicht konfiguriert."
            );
        }

        List<BankTransactionRow> rows = csvParser.parse(bytes);

        // Mehrere Buchungen mit derselben Bestellnummer
        // dürfen nicht automatisch freigegeben werden.
        Map<String, Integer> referenceCounts = new HashMap<>();

        for (BankTransactionRow row : rows) {
            for (String reference : row.references()) {
                referenceCounts.merge(reference, 1, Integer::sum);
            }
        }

        List<CsvPreviewResult.Item> items = new ArrayList<>();
        int ignored = 0;

        for (BankTransactionRow row : rows) {
            if (row.references().isEmpty()) {
                ignored++;
                continue;
            }

            items.add(checkRow(row, referenceCounts));
        }

        int ready = (int) items.stream()
                .filter(item -> item.status() == READY)
                .count();

        return new CsvPreviewResult(
                rows.size(),
                ignored,
                ready,
                items.size() - ready,
                items,
                sha256(bytes)
        );
    }

    private CsvPreviewResult.Item checkRow(
            BankTransactionRow row,
            Map<String, Integer> referenceCounts
    ) {
        if (row.references().size() != 1) {
            return item(
                    row, null, MULTIPLE_REFERENCES,
                    "Mehrere Bestellnummern in einer Buchung."
            );
        }

        String reference = row.references().getFirst();

        if (referenceCounts.getOrDefault(reference, 0) > 1) {
            return item(
                    row, reference, DUPLICATE_REFERENCE,
                    "Bestellnummer kommt mehrfach im Export vor."
            );
        }

        if (!"EUR".equalsIgnoreCase(row.currency())) {
            return item(
                    row, reference, NON_EUR,
                    "Buchung ist nicht in EUR."
            );
        }

        if (row.amount().signum() <= 0) {
            return item(
                    row, reference, NOT_CREDIT,
                    "Keine positive Gutschrift."
            );
        }

        Order order = orderRepository.findByPublicId(reference)
                .orElse(null);

        if (order == null) {
            return item(
                    row, reference, ORDER_NOT_FOUND,
                    "Keine passende Bestellung gefunden."
            );
        }

        if (order.getStatus() == OrderStatus.PAID) {
            return item(
                    row, reference, ALREADY_PAID,
                    "Bestellung ist bereits bezahlt. Bitte prüfen."
            );
        }

        if (order.getPaymentMethod() != PaymentMethod.BANK_TRANSFER) {
            return item(
                    row, reference, WRONG_METHOD,
                    "Bestellung verwendet keine Banküberweisung."
            );
        }

        if (order.getStatus() != OrderStatus.PAYMENT_PENDING) {
            return item(
                    row, reference, NOT_PENDING,
                    "Bestellung wartet nicht mehr auf Zahlung."
            );
        }

        if (order.shouldExpirePayment()) {
            return item(
                    row, reference, ORDER_EXPIRED,
                    "Zahlungsfrist ist abgelaufen."
            );
        }

        if (order.getConcert().getStatus() != ConcertStatus.PUBLISHED) {
            return item(
                    row, reference, CONCERT_UNAVAILABLE,
                    "Konzert ist nicht mehr veröffentlicht."
            );
        }

        if (order.getTotalAmount().compareTo(row.amount()) != 0) {
            return item(
                    row, reference, AMOUNT_MISMATCH,
                    "Betrag stimmt nicht überein."
            );
        }

        return item(
                row, reference, READY,
                "Zahlung kann zugeordnet werden."
        );
    }

    private CsvPreviewResult.Item item(
            BankTransactionRow row,
            String reference,
            CsvPreviewResult.Status status,
            String message
    ) {
        return new CsvPreviewResult.Item(
                row.rowNumber(),
                row.bookingDate(),
                reference,
                row.amount(),
                status,
                message
        );
    }



    private String sha256(byte[] bytes) {
        try {
            var digest = java.security.MessageDigest
                    .getInstance("SHA-256");

            return java.util.HexFormat.of()
                    .formatHex(digest.digest(bytes));

        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 ist nicht verfügbar.",
                    exception
            );
        }
    }
}
