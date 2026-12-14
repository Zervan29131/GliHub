package com.glihub.ehs;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.glihub.ehs.engine.DeterministicSafetyEngine;

/**
 * P0-03 四大确定性安全评价算法 Golden Master 基准测试与边界/AI 隔离防御测试。
 */
public class DeterministicSafetyEngineGoldenTest
{
    @Test
    public void testDowFeiGoldenMasterAndThresholds()
    {
        // Historical default case: Methanol MF=16, F1=2.0, F2=1.9, C=0.72
        Map<String, Object> r = DeterministicSafetyEngine.computeDow(16.0, 2.0, 1.9, 0.72);
        assertEquals("3.80", r.get("f3"));
        assertEquals("60.80", r.get("fei"));
        assertEquals("43.78", r.get("compensatedFei"));
        assertEquals("15.56", r.get("radius"));
        assertEquals("761.09", r.get("area"));
        assertEquals("较轻（61~96）", r.get("level"));
        assertEquals("最轻（1~60）", r.get("compLevel"));

        // Exact F3 cap = 8.0 and upper boundary thresholds
        Map<String, Object> capped = DeterministicSafetyEngine.computeDow(21.0, 4.0, 3.0, 1.0);
        assertEquals("8.00", capped.get("f3"));
        assertEquals("168.00", capped.get("fei"));
        assertEquals("非常大（>158）", capped.get("level"));

        assertEquals("最轻（1~60）", DeterministicSafetyEngine.computeDow(15.0, 2.0, 2.0, 1.0).get("level")); // 60.0
        assertEquals("中等（97~127）", DeterministicSafetyEngine.computeDow(13.0, 4.0, 2.0, 1.0).get("level")); // 13*8=104.0
        assertEquals("很大（128~158）", DeterministicSafetyEngine.computeDow(16.0, 4.0, 2.0, 1.0).get("level")); // 128.0
    }

    @Test
    public void testLecGoldenMasterAndBoundaries()
    {
        Map<String, Object> base = DeterministicSafetyEngine.computeLec(3.0, 6.0, 7.0);
        assertEquals("126.00", base.get("d"));
        assertEquals("3级风险（显著危险）", base.get("grade"));
        assertEquals("限期整改", base.get("levelText"));

        assertEquals("1级风险（极其危险）", DeterministicSafetyEngine.computeLec(6.0, 6.0, 15.0).get("grade")); // 540
        assertEquals("2级风险（高度危险）", DeterministicSafetyEngine.computeLec(6.0, 6.0, 7.0).get("grade")); // 252
        assertEquals("4级风险（一般危险）", DeterministicSafetyEngine.computeLec(1.0, 3.0, 7.0).get("grade")); // 21
        assertEquals("5级风险（稍有危险）", DeterministicSafetyEngine.computeLec(0.5, 2.0, 3.0).get("grade")); // 3
    }

    @Test
    public void testTntGoldenMaster()
    {
        // Wf=5000, alpha=0.04, Qf=19930, Qtnt=4520 -> Wtnt = 881.86
        Map<String, Object> tnt = DeterministicSafetyEngine.computeTnt(5000.0, 0.04, 19930.0, 4520.0);
        assertEquals("881.86", tnt.get("wtnt"));
        assertEquals("12.98", tnt.get("r1"));
        assertEquals("32.60", tnt.get("r2"));
        assertEquals("60.41", tnt.get("r3"));
        assertEquals("28.43", tnt.get("r4"));
    }

    @Test
    public void testSclGoldenMaster()
    {
        Map<String, Object> scl = DeterministicSafetyEngine.computeScl(List.of(
                Map.of("name", "item1", "result", "符合"),
                Map.of("name", "item2", "result", "不符合"),
                Map.of("name", "item3", "result", "不适用"),
                Map.of("name", "item4", "result", "符合")
        ));
        assertEquals(4, scl.get("total"));
        assertEquals(2, scl.get("pass"));
        assertEquals(1, scl.get("fail"));
        assertEquals(67, scl.get("rate"));
    }

    @Test
    public void testIllegalInputsAndAiInjectionBlocked()
    {
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.computeDow(Double.NaN, 2, 2, 0.7));
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.computeDow(50.0, 2, 2, 0.7));
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.computeLec(3.0, 6.0, 500.0));
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.computeTnt(-10.0, 0.04, 19930.0, 4520.0));
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.computeScl(List.of(Map.of("result", "未知"))));

        // AI attempting to inject final calculated output keys must be rejected
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.sanitizeAiRecommendedParams(
                "DOW", Map.of("mf", 16, "f1", 2.0, "f2", 1.9, "cFactor", 0.72, "fei", 1.0)
        ));
        // AI suggesting out-of-range LEC parameter must be rejected
        assertThrows(IllegalArgumentException.class, () -> DeterministicSafetyEngine.sanitizeAiRecommendedParams(
                "LEC", Map.of("l", 99.0, "e", 6.0, "c", 7.0)
        ));

        Map<String, Object> ok = DeterministicSafetyEngine.sanitizeAiRecommendedParams(
                "LEC", Map.of("l", 6, "e", 6, "c", 7)
        );
        assertEquals(6.0, ok.get("l"));
    }
}
