package accordion_symphonic.ticketing.mail;

import accordion_symphonic.ticketing.order.Order;
import accordion_symphonic.ticketing.ticket.dto.TicketResponse;
import accordion_symphonic.ticketing.ticket.service.TicketPdfService;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Slf4j
@Service
public class TicketEmailService {

    private final JavaMailSender mailSender;
    private final TicketPdfService ticketPdfService;

    private final String from;
    private final String fromName;

    public TicketEmailService(
            JavaMailSender mailSender,
            TicketPdfService ticketPdfService,
            @Value("${ticketing.mail.from}") String from,
            @Value("${ticketing.mail.from-name}") String fromName
    ) {
        this.mailSender = mailSender;
        this.ticketPdfService = ticketPdfService;
        this.from = from;
        this.fromName = fromName;
    }

    public void sendEmail(Order order, List<TicketResponse> tickets) {
        MimeMessage message = mailSender.createMimeMessage();

        try {
            MimeMessageHelper helper = createHelper(order, message);
            helper.setText(buildText(order, tickets), false);

            byte[] ticketPdf = ticketPdfService.createTicketPdf(order, tickets);

            helper.addAttachment(
                    buildAttachmentFilename(order),
                    new ByteArrayResource(ticketPdf),
                    MediaType.APPLICATION_PDF_VALUE
            );

            log.info(
                    "Versende Ticket-E-Mail für Bestellung {} ({} Tickets, {} Bytes PDF).",
                    order.getPublicId(),
                    tickets.size(),
                    ticketPdf.length
            );

            mailSender.send(message);

            log.info(
                    "Ticket-E-Mail für Bestellung {} erfolgreich an SMTP übergeben.",
                    order.getPublicId()
            );

        } catch (MessagingException
                 | MailException
                 | UnsupportedEncodingException exception) {
            throw new IllegalStateException(
                    "Ticket-E-Mail für Bestellung "
                            + order.getPublicId()
                            + " konnte nicht versendet werden.",
                    exception
            );
        }
    }

    private @NonNull MimeMessageHelper createHelper(Order order, MimeMessage message) throws MessagingException, UnsupportedEncodingException {
        MimeMessageHelper helper = new MimeMessageHelper(
                message,
                true,
                StandardCharsets.UTF_8.name()
        );

        helper.setFrom(new InternetAddress(
                from,
                fromName,
                StandardCharsets.UTF_8.name()
        ));

        helper.setTo(order.getCustomerEmail());
        helper.setSubject("Ihre Tickets für " + order.getConcert().getTitle()
            + " - " + order.getPublicId()
        );
        return helper;
    }

    private String buildText(Order order, List<TicketResponse> tickets) {
        StringBuilder text = new StringBuilder();

        text.append("Hallo,\n\n");
        text.append("vielen Dank für Ihre Bestellung!\n\n");

        text.append("Wir haben Ihre Zahlung erhalten.\n");

        text.append("Ihre Tickets für ")
                .append(order.getConcert().getTitle())
                .append(" finden Sie im PDF-Anhang.\n\n");

        text.append("IHRE BESTELLUNG\n\n");

        text.append("Konzert: ")
                .append(order.getConcert().getTitle())
                .append("\n");

        text.append("Bestellnummer: ")
                .append(order.getPublicId())
                .append("\n");

        text.append("Anzahl der Tickets: ")
                .append(tickets.size())
                .append("\n");

        text.append("Zahlungsstatus: Bezahlt\n\n");

        text.append("Enthaltene Tickets:\n\n");

        for (TicketResponse ticket : tickets) {
            text.append("- Kategorie: ")
                    .append(ticket.ticketCategoryName())
                    .append("\n");
        }

        text.append("\nBitte bringen Sie Ihre Tickets digital oder ")
                .append("ausgedruckt zum Einlass mit.\n\n");

        text.append("Hinweis: Im Kongresszentrum ist ausschließlich ")
                .append("Kartenzahlung möglich.\n\n");

        text.append("Wir freuen uns auf einen tollen Konzertabend ")
                .append("mit Ihnen!\n\n");

        text.append("Musikalische Grüße\n");
        text.append("Ihr ReiMa Konzertorchester\n");

        return text.toString();
    }

    private String buildAttachmentFilename(Order order) {
        if (order.getPublicId() == null) {
            return "tickets.pdf";
        }

        return "tickets-" + order.getPublicId() + ".pdf";
    }
}