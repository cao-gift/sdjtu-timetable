package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class AbsenceBookOverviewTest {

    private static Timetable.Course courseWithWeeks(String name, int weeks) {
        Timetable.Course c = new Timetable.Course();
        c.name = name;
        Timetable.Session s = new Timetable.Session();
        s.dayOfWeek = 1;
        s.startSection = 1;
        s.endSection = 2;
        for (int w = 1; w <= weeks; w++) s.weeks.add(w);
        c.sessions.add(s);
        return c;
    }

    @Test
    public void sortsByRiskExceededThenWarnThenRatio() {
        Timetable t = new Timetable();
        t.courses.add(courseWithWeeks("线性代数", 12));  // limit 4
        t.courses.add(courseWithWeeks("高等数学", 9));   // limit 3
        t.courses.add(courseWithWeeks("大学物理", 15));  // limit 5

        AbsenceBook book = new AbsenceBook();
        book.bump("大学物理", 1, 4); // 4/5 = 80% warn
        book.bump("高等数学", 1, 4); // 4/3 > limit exceeded
        book.bump("线性代数", 0, 1); // 1/4 = 25% ok

        List<AbsenceBook.OverviewEntry> list = book.buildOverview(t, 16);
        assertEquals(3, list.size());
        assertEquals("高等数学", list.get(0).courseName);
        assertTrue(list.get(0).exceeded);
        assertTrue(list.get(0).warn);

        assertEquals("大学物理", list.get(1).courseName);
        assertFalse(list.get(1).exceeded);
        assertTrue(list.get(1).warn);

        assertEquals("线性代数", list.get(2).courseName);
        assertFalse(list.get(2).warn);
        assertEquals(0.25, list.get(2).ratio, 0.01);
    }
}
