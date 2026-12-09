package com.sentio.market;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/** Versioned NSE cash-market calendar. Unknown years and pending sessions fail closed. */
@Component
public class NseExchangeCalendar {
    public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    public static final String SOURCE = "https://www.nseindia.com/api/holiday-master?type=trading";
    private final Map<LocalDate, SessionStatus> exceptions;

    public NseExchangeCalendar() {
        Map<LocalDate, SessionStatus> loaded = new HashMap<>();
        try (var input = NseReference.CALENDAR.open()) {
            try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                if (!"date,status".equals(reader.readLine())) throw new IllegalStateException("Invalid NSE calendar header");
                for (String line; (line = reader.readLine()) != null;) {
                    String[] fields = line.split(",", -1);
                    if (fields.length != 2 || loaded.putIfAbsent(LocalDate.parse(fields[0]),
                            SessionStatus.valueOf(fields[1])) != null) {
                        throw new IllegalStateException("Invalid NSE calendar row");
                    }
                }
            }
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot read NSE calendar", error);
        }
        exceptions = Map.copyOf(loaded);
    }

    public SessionStatus status(LocalDate date) {
        if (date.getYear() != 2026) throw new IllegalArgumentException("NSE calendar year not loaded: " + date.getYear());
        SessionStatus exception = exceptions.get(date);
        if (exception != null) return exception;
        DayOfWeek day = date.getDayOfWeek();
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
                ? SessionStatus.CLOSED : SessionStatus.REGULAR;
    }

    public LocalDate nextConfirmedSession(LocalDate date) {
        for (LocalDate candidate = date.plusDays(1); candidate.getYear() == date.getYear(); candidate = candidate.plusDays(1)) {
            SessionStatus status = status(candidate);
            if (status == SessionStatus.SPECIAL_PENDING)
                throw new IllegalStateException("NSE special session awaits confirmed timing: " + candidate);
            if (status == SessionStatus.REGULAR || status == SessionStatus.SPECIAL) return candidate;
        }
        throw new IllegalArgumentException("Next NSE session needs the following calendar year");
    }

    public enum SessionStatus { REGULAR, CLOSED, SPECIAL, SPECIAL_PENDING }
}
