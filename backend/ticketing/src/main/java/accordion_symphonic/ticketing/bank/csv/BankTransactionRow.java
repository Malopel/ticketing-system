package accordion_symphonic.ticketing.bank.csv;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

record BankTransactionRow(
        long rowNumber,
        LocalDate bookingDate,
        BigDecimal amount,
        String currency,
        List<String> references
) {
}