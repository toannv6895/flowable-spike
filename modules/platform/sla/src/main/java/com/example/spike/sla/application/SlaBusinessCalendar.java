package com.example.spike.sla.application;

import com.example.spike.sla.domain.WorkingSchedule;

/**
 * SPI for custom business calendars (businessCalendarType=custom).
 * Register a Spring bean; the definition references it by name() in
 * businessCalendarValue.
 */
public interface SlaBusinessCalendar {

    String name();

    WorkingSchedule schedule();
}
