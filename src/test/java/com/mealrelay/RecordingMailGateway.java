package com.mealrelay;

import com.mealrelay.service.mail.MailGateway;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keeps every message in memory so tests can read the links in them. */
public class RecordingMailGateway implements MailGateway {

    private static final Pattern TOKEN = Pattern.compile("#([A-Za-z0-9_-]{43})");

    private final List<OutgoingMail> sent = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean failing;

    @Override
    public void send(OutgoingMail mail) {
        if (failing) {
            throw new MailSendException("the mail server is down", null);
        }
        sent.add(mail);
    }

    public void clear() {
        sent.clear();
        failing = false;
    }

    public void failFromNowOn() {
        failing = true;
    }

    public List<OutgoingMail> all() {
        return List.copyOf(sent);
    }

    public List<OutgoingMail> to(String address) {
        return sent.stream().filter(m -> m.to().equalsIgnoreCase(address)).toList();
    }

    /** The one-time token in the link of a message (the part after "#"). */
    public static String tokenIn(OutgoingMail mail) {
        Matcher matcher = TOKEN.matcher(mail.text());
        if (!matcher.find()) {
            throw new IllegalStateException("No link with a token in the message: " + mail.subject());
        }
        return matcher.group(1);
    }
}
