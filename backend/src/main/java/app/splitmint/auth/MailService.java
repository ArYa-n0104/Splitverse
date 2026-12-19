package app.splitmint.auth;

import app.splitmint.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/** Plain-text transactional email. Plain text means no HTML injection through names. */
@Service
public class MailService {
    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private final JavaMailSender sender;
    private final AppProperties props;

    public MailService(JavaMailSender sender, AppProperties props) {
        this.sender = sender;
        this.props = props;
    }

    public void send(String to, String subject, String body) {
        if (app.splitmint.demo.DemoService.isDemoEmail(to)) return;   // made-up demo people have no inbox
        if (!props.mailEnabled()) {
            if (props.devMode() || props.mailLog()) log.info("[mail not sent] to={} subject={}\n{}", to, subject, body);
            return;
        }
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(props.mailFrom());
            m.setTo(to);
            m.setSubject(subject);
            m.setText(body + "\n\n- Splitmint\nIf you didn't expect this email, you can ignore it.");
            sender.send(m);
        } catch (Exception e) {
            // Never fail a request (or reveal whether an account exists) because mail is down.
            log.warn("Could not send '{}' email: {}", subject, e.getMessage());
        }
    }

    public String link(String path) { return props.baseUrl() + path; }
}
