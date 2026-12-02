package accordion_symphonic.ticketing.bank.csv;

import accordion_symphonic.ticketing.bank.dto.BankTransferProperties;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class VolksbankCsvParser {

    private static final Pattern ORDER_REFERENCE =
            Pattern.compile(
                    "(?<![A-Z0-9])AS-[A-F0-9]{4}-[A-F0-9]{4}-[A-F0-9]{4}(?![A-Z0-9])"
            );

    private static final Pattern GERMAN_AMOUNT =
            Pattern.compile(
                    "[+-]?(?:\\d{1,3}(?:\\.\\d{3})+|\\d+)(?:,\\d{1,2})?"
            );

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.uuuu");

    private static final List<String> REQUIRED_COLUMNS = List.of(
            "IBAN Auftragskonto",
            "Buchungstag",
            "Betrag",
            "Waehrung",
            "Verwendungszweck"
    );

    private final BankTransferProperties bankProperties;

    VolksbankCsvParser(BankTransferProperties bankProperties) {
        this.bankProperties = bankProperties;
    }

    public List<BankTransactionRow> parse(byte[] bytes) {
        String content = decode(bytes);

        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }

        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setDelimiter(';')
                .setQuote('"')
                .setIgnoreSurroundingSpaces(true)
                .setIgnoreEmptyLines(true)
                .setHeader()
                .setSkipHeaderRecord(true)
                .get();

        try (CSVParser parser =
                     format.parse(new StringReader(content))) {

            for (String column : REQUIRED_COLUMNS) {
                if (!parser.getHeaderMap().containsKey(column)) {
                    throw new IllegalArgumentException(
                            "CSV-Spalte fehlt: " + column
                    );
                }
            }

            List<BankTransactionRow> rows = new ArrayList<>();

            for (CSVRecord record : parser) {
                if (rows.size() >= 5000) {
                    throw new IllegalArgumentException(
                            "CSV enthält zu viele Buchungen."
                    );
                }

                try {
                    String expectedIban =
                            normalizeIban(bankProperties.iban());

                    String actualIban = normalizeIban(
                            record.get("IBAN Auftragskonto")
                    );

                    if (!expectedIban.equals(actualIban)) {
                        throw new IllegalArgumentException(
                                "Der Export gehört nicht zum konfigurierten Vereinskonto."
                        );
                    }

                    rows.add(new BankTransactionRow(
                            record.getRecordNumber() + 1,
                            LocalDate.parse(
                                    record.get("Buchungstag").trim(),
                                    DATE_FORMAT
                            ),
                            parseAmount(record.get("Betrag")),
                            record.get("Waehrung").trim(),
                            extractReferences(
                                    record.get("Verwendungszweck")
                            )
                    ));

                } catch (RuntimeException exception) {
                    throw new IllegalArgumentException(
                            "CSV-Datensatz " +
                                    record.getRecordNumber() +
                                    " konnte nicht geprüft werden.",
                            exception
                    );
                }
            }

            return rows;

        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "CSV-Datei konnte nicht gelesen werden.",
                    exception
            );
        }
    }

    private String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();

        } catch (CharacterCodingException exception) {
            // Häufig bei deutschen Bank-CSV-Exporten
            return new String(
                    bytes,
                    Charset.forName("windows-1252")
            );
        }
    }

    private BigDecimal parseAmount(String value) {
        String cleaned = value.trim()
                .replace("\u00A0", "")
                .replace(" ", "");

        if (!GERMAN_AMOUNT.matcher(cleaned).matches()) {
            throw new IllegalArgumentException(
                    "Ungültiges deutsches Betragsformat."
            );
        }

        return new BigDecimal(
                cleaned.replace(".", "").replace(",", ".")
        );
    }

    private String normalizeIban(String value) {
        return value.replaceAll("\\s+", "")
                .toUpperCase(Locale.ROOT);
    }


    private List<String> extractReferences(String purpose) {
        if (purpose == null) {
            return List.of();
        }

        Matcher matcher = ORDER_REFERENCE.matcher(
                purpose.toUpperCase(Locale.ROOT)
        );

        Set<String> references = new LinkedHashSet<>();

        while (matcher.find()) {
            references.add(matcher.group());
        }

        return List.copyOf(references);
    }

}