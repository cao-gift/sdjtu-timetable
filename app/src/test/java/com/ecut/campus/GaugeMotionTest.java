package com.ecut.campus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** 校验统一动效语言核心物理曲线与边界函数。 */
public class GaugeMotionTest {

    @Test
    public void rubberBand_isSymmetricMonotonicAndBounded() {
        assertEquals(0f, GaugeMotion.rubberBand(0f, 100f), 1e-6f);
        assertEquals(0f, GaugeMotion.rubberBand(50f, 0f), 1e-6f);

        float a = GaugeMotion.rubberBand(20f, 100f);
        float b = GaugeMotion.rubberBand(100f, 100f);
        float c = GaugeMotion.rubberBand(1000f, 100f);
        assertTrue(a > 0f && a < b && b < c && c < 100f);

        // 对称性：反向拖动输出精确相反数
        assertEquals(-a, GaugeMotion.rubberBand(-20f, 100f), 1e-5f);
        assertEquals(-b, GaugeMotion.rubberBand(-100f, 100f), 1e-5f);
    }

    @Test
    public void unifiedSpringParameters_areCriticallyDampedAndOrdered() {
        assertTrue(GaugeMotion.STIFFNESS_PRESS > GaugeMotion.STIFFNESS_SNAPPY);
        assertTrue(GaugeMotion.STIFFNESS_SNAPPY > GaugeMotion.STIFFNESS_SMOOTH);
        assertTrue(GaugeMotion.STIFFNESS_SMOOTH > GaugeMotion.STIFFNESS_GENTLE);

        assertTrue(GaugeMotion.DAMPING_SNAPPY >= 0.85f && GaugeMotion.DAMPING_SNAPPY <= 1.0f);
        assertTrue(GaugeMotion.DAMPING_SMOOTH >= 0.85f && GaugeMotion.DAMPING_SMOOTH <= 1.0f);
        assertTrue(GaugeMotion.DAMPING_GENTLE >= 0.85f && GaugeMotion.DAMPING_GENTLE <= 1.0f);
    }
}
