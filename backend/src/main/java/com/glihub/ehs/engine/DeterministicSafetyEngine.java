package com.glihub.ehs.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * GliHub 3.0 确定性工业安全评价计算引擎（Dow F&EI、LEC、TNT 当量、SCL）。
 * <p>
 * 工程安全边界：
 * 1. 本引擎零 AI/网络依赖，完全由确定性数学公式与法定阈值表驱动；
 * 2. AI 建议参数必须经过本引擎的类型、单位、物理范围校验与工程师人工确认，禁止覆盖正式结果；
 * 3. 本引擎输出仅用于安全管理与决策支持，严禁作为 SIS/ESD/安全联锁系统独立触发依据。
 */
public final class DeterministicSafetyEngine
{
    public static final String CONTENT_SOURCE_DETERMINISTIC = "DETERMINISTIC_ENGINE";
    public static final String ALGORITHM_VERSION = "3.0.1";
    public static final String SIS_ESD_BOUNDARY_NOTICE =
            "【安全边界声明】GliHub 仅用于工业 EHS 安全管理与决策支持；AI 输出仅供参考且须经注册安全工程师人工复核，严禁作为 SIS、ESD 或安全联锁控制系统的独立动作依据。";

    private static final Set<String> DERIVED_OUTPUT_KEYS = Set.of(
            "f3", "fei", "compensatedFei", "radius", "area", "level", "compLevel",
            "d", "grade", "levelText", "advice", "wtnt", "r1", "r2", "r3", "r4", "riskGrade"
    );

    private static final Set<String> VALID_SCL_RESULTS = Set.of("符合", "不符合", "不适用");

    private DeterministicSafetyEngine()
    {
    }

    public static Map<String, Object> computeDow(double mf, double f1, double f2, double cFactor)
    {
        requireRange("mf", mf, 1.0, 40.0);
        requireRange("f1", f1, 1.0, 10.0);
        requireRange("f2", f2, 1.0, 10.0);
        requireRange("cFactor", cFactor, 0.1, 1.0);

        double f3 = Math.min(f1 * f2, 8.0);
        double fei = mf * f3;
        double compFei = fei * cFactor;
        double radius = 0.256 * fei;
        double area = Math.PI * radius * radius;

        DowGrade g1 = evalDowGrade(fei);
        DowGrade g2 = evalDowGrade(compFei);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("f3", fmt2(f3));
        out.put("fei", fmt2(fei));
        out.put("compensatedFei", fmt2(compFei));
        out.put("radius", fmt2(radius));
        out.put("area", fmt2(area));
        out.put("level", g1.level);
        out.put("tagType", g1.tagType);
        out.put("compLevel", g2.level);
        out.put("compTagType", g2.tagType);
        out.put("engineSource", CONTENT_SOURCE_DETERMINISTIC);
        out.put("algorithmVersion", ALGORITHM_VERSION);
        out.put("formulaVersion", "DOW-FEI-7TH-2026");
        out.put("coefficientVersion", "DOW-MF-F3-CAP8");
        out.put("standardReference", "Dow Fire & Explosion Index Hazard Classification Guide (7th Ed.)");
        out.put("calculationSteps", List.of(
                "F3 = min(F1 * F2, 8.0) = " + fmt2(f3),
                "F&EI = MF * F3 = " + fmt2(fei),
                "Compensated F&EI = F&EI * C = " + fmt2(compFei),
                "Exposure Radius R = 0.256 * F&EI = " + fmt2(radius) + "m, Area = " + fmt2(area) + "m2"
        ));
        return out;
    }

    public static Map<String, Object> computeLec(double l, double e, double c)
    {
        requireRange("l", l, 0.1, 10.0);
        requireRange("e", e, 0.5, 10.0);
        requireRange("c", c, 1.0, 100.0);

        double d = l * e * c;
        String grade;
        String levelText;
        String tagType;
        String advice;
        if (d > 320.0)
        {
            grade = "1级风险（极其危险）";
            levelText = "立即停止作业";
            tagType = "danger";
            advice = "必须立即停产整顿，彻底消除重大隐患后方可恢复。";
        }
        else if (d >= 160.0)
        {
            grade = "2级风险（高度危险）";
            levelText = "需立即整改";
            tagType = "danger";
            advice = "立即采取工程联锁与专项防护措施降低风险。";
        }
        else if (d >= 70.0)
        {
            grade = "3级风险（显著危险）";
            levelText = "限期整改";
            tagType = "warning";
            advice = "严格落实特殊作业许可票证与专人现场监护。";
        }
        else if (d >= 20.0)
        {
            grade = "4级风险（一般危险）";
            levelText = "需要注意";
            tagType = "info";
            advice = "加强日常岗位规程抽查与个体防护穿戴检查。";
        }
        else
        {
            grade = "5级风险（稍有危险）";
            levelText = "风险可接受";
            tagType = "success";
            advice = "维持常态化安全巡检。";
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("d", fmt2(d));
        out.put("grade", grade);
        out.put("levelText", levelText);
        out.put("tagType", tagType);
        out.put("advice", advice);
        out.put("engineSource", CONTENT_SOURCE_DETERMINISTIC);
        out.put("algorithmVersion", ALGORITHM_VERSION);
        out.put("formulaVersion", "LEC-D-2026");
        out.put("coefficientVersion", "LEC-5LEVEL-320-160-70-20");
        out.put("standardReference", "Graham & Kinney LEC Semi-Quantitative Risk Evaluation");
        out.put("calculationSteps", List.of(
                "D = L * E * C = " + fmt2(l) + " * " + fmt2(e) + " * " + fmt2(c) + " = " + fmt2(d),
                "Threshold Classification = " + grade
        ));
        return out;
    }

    public static Map<String, Object> computeTnt(double wfKg, double alpha, double qfKjKg, double qtntKjKg)
    {
        requireRange("wf", wfKg, 0.001, 1_000_000.0);
        requireRange("alpha", alpha, 0.01, 0.20);
        requireRange("qf", qfKjKg, 1000.0, 200_000.0);
        requireRange("qtnt", qtntKjKg, 1000.0, 20_000.0);

        double wtnt = (alpha * wfKg * qfKjKg) / qtntKjKg;
        double safeWtnt = Math.max(wtnt, 0.001);
        double cbrt = Math.cbrt(safeWtnt);
        double r1 = 13.6 * Math.pow(safeWtnt / 1000.0, 0.37);
        double r2 = 3.4 * cbrt;
        double r3 = 6.3 * cbrt;
        double r4 = (4.6 * cbrt) / Math.pow(1.0 + Math.pow(3175.0 / safeWtnt, 2.0), 1.0 / 6.0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("wtnt", fmt2(wtnt));
        out.put("r1", fmt2(r1));
        out.put("r2", fmt2(r2));
        out.put("r3", fmt2(r3));
        out.put("r4", fmt2(r4));
        out.put("wtntRaw", round2(wtnt));
        out.put("r1Raw", round2(r1));
        out.put("r2Raw", round2(r2));
        out.put("r3Raw", round2(r3));
        out.put("r4Raw", round2(r4));
        out.put("engineSource", CONTENT_SOURCE_DETERMINISTIC);
        out.put("algorithmVersion", ALGORITHM_VERSION);
        out.put("formulaVersion", "TNT-VCE-2026");
        out.put("coefficientVersion", "TNT-4520KJ-OVERPRESSURE");
        out.put("standardReference", "AQ/T 3034 / GB 36894 VCE TNT Equivalent Consequence Model");
        out.put("calculationSteps", List.of(
                "Wtnt = (alpha * Wf * Qf) / Qtnt = " + fmt2(wtnt) + " kg",
                "Consequence Radii (m): R1=" + fmt2(r1) + ", R2=" + fmt2(r2) + ", R3=" + fmt2(r3) + ", R4=" + fmt2(r4)
        ));
        return out;
    }

    public static Map<String, Object> computeScl(List<Map<String, Object>> items)
    {
        if (items == null || items.isEmpty() || items.size() > 500)
        {
            throw new IllegalArgumentException("SCL 检查表条目数必须在 1~500 之间");
        }
        int total = items.size();
        int pass = 0;
        int fail = 0;
        int applicable = 0;
        for (int i = 0; i < items.size(); i++)
        {
            Map<String, Object> row = items.get(i);
            String res = row != null && row.get("result") != null ? String.valueOf(row.get("result")).trim() : "";
            if (!VALID_SCL_RESULTS.contains(res))
            {
                throw new IllegalArgumentException("SCL 第 " + (i + 1) + " 行结果非法（仅允许 符合/不符合/不适用）: " + res);
            }
            if (!"不适用".equals(res))
            {
                applicable++;
                if ("符合".equals(res))
                {
                    pass++;
                }
                else
                {
                    fail++;
                }
            }
        }
        int rate = applicable == 0 ? 100 : (int) Math.round((pass * 100.0) / applicable);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("pass", pass);
        out.put("fail", fail);
        out.put("rate", rate);
        out.put("engineSource", CONTENT_SOURCE_DETERMINISTIC);
        out.put("algorithmVersion", ALGORITHM_VERSION);
        out.put("formulaVersion", "SCL-RATE-2026");
        out.put("coefficientVersion", "SCL-APPLICABLE-PASS-RATIO");
        out.put("standardReference", "AQ/T 3034 Safety Checklist Analysis (SCL)");
        out.put("calculationSteps", List.of(
                "Applicable = " + applicable + " (Total " + total + "), Pass = " + pass + ", Fail = " + fail,
                "Compliance Rate = " + rate + "%"
        ));
        return out;
    }

    /**
     * 严格过滤并校验 AI 建议参数：禁止注入派生计算结果，强制检查数据类型与物理边界。
     */
    public static Map<String, Object> sanitizeAiRecommendedParams(String method, Map<String, Object> rawParams)
    {
        if (rawParams == null || rawParams.isEmpty())
        {
            throw new IllegalArgumentException("AI 建议参数不能为空");
        }
        for (String key : rawParams.keySet())
        {
            if (DERIVED_OUTPUT_KEYS.contains(key))
            {
                throw new IllegalArgumentException("AI 建议不得包含派生计算结论或定级字段: " + key);
            }
        }
        String m = method == null ? "LEC" : method.trim().toUpperCase(Locale.ROOT);
        Map<String, Object> clean = new LinkedHashMap<>();
        if ("DOW".equals(m))
        {
            double mf = toStrictFiniteDouble("mf", rawParams.get("mf"));
            double f1 = toStrictFiniteDouble("f1", rawParams.get("f1"));
            double f2 = toStrictFiniteDouble("f2", rawParams.get("f2"));
            double cFactor = toStrictFiniteDouble("cFactor", rawParams.get("cFactor"));
            requireRange("mf", mf, 1.0, 40.0);
            requireRange("f1", f1, 1.0, 10.0);
            requireRange("f2", f2, 1.0, 10.0);
            requireRange("cFactor", cFactor, 0.1, 1.0);
            clean.put("mf", round2(mf));
            clean.put("f1", round2(f1));
            clean.put("f2", round2(f2));
            clean.put("cFactor", round2(cFactor));
        }
        else if ("LEC".equals(m))
        {
            double l = toStrictFiniteDouble("l", rawParams.get("l"));
            double e = toStrictFiniteDouble("e", rawParams.get("e"));
            double c = toStrictFiniteDouble("c", rawParams.get("c"));
            requireRange("l", l, 0.1, 10.0);
            requireRange("e", e, 0.5, 10.0);
            requireRange("c", c, 1.0, 100.0);
            clean.put("l", round2(l));
            clean.put("e", round2(e));
            clean.put("c", round2(c));
        }
        else
        {
            throw new IllegalArgumentException("不支持的 AI 参数推荐评价方法: " + m);
        }
        return clean;
    }

    @SuppressWarnings("unchecked")
    public static EvaluatedOutcome evaluateFromInputs(String method, Map<String, Object> inputs)
    {
        if (inputs == null)
        {
            throw new IllegalArgumentException("评价输入参数不能为空");
        }
        String m = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        switch (m)
        {
            case "DOW":
            {
                double mf = toStrictFiniteDouble("mf", inputs.get("mf"));
                double f1 = toStrictFiniteDouble("f1", inputs.get("f1"));
                double f2 = toStrictFiniteDouble("f2", inputs.get("f2"));
                double cFactor = toStrictFiniteDouble("cFactor", inputs.get("cFactor"));
                Map<String, Object> metrics = computeDow(mf, f1, f2, cFactor);
                return new EvaluatedOutcome(metrics, String.valueOf(metrics.get("compLevel")));
            }
            case "LEC":
            {
                double l = toStrictFiniteDouble("l", inputs.get("l"));
                double e = toStrictFiniteDouble("e", inputs.get("e"));
                double c = toStrictFiniteDouble("c", inputs.get("c"));
                Map<String, Object> metrics = computeLec(l, e, c);
                return new EvaluatedOutcome(metrics, String.valueOf(metrics.get("grade")));
            }
            case "TNT":
            {
                double wf = toStrictFiniteDouble("wf", inputs.get("wf"));
                double alpha = inputs.get("alpha") != null ? toStrictFiniteDouble("alpha", inputs.get("alpha")) : 0.04;
                double qf = toStrictFiniteDouble("qf", inputs.get("qf"));
                double qtnt = inputs.get("qtnt") != null ? toStrictFiniteDouble("qtnt", inputs.get("qtnt")) : 4520.0;
                Map<String, Object> metrics = computeTnt(wf, alpha, qf, qtnt);
                return new EvaluatedOutcome(metrics, "R1=" + metrics.get("r1") + "m");
            }
            case "SCL":
            {
                Object rawItems = inputs.get("items");
                List<Map<String, Object>> items = new ArrayList<>();
                if (rawItems instanceof List<?> list)
                {
                    for (Object o : list)
                    {
                        if (o instanceof Map<?, ?> mp)
                        {
                            items.add((Map<String, Object>) mp);
                        }
                    }
                }
                Map<String, Object> metrics = computeScl(items);
                int rate = ((Number) metrics.get("rate")).intValue();
                return new EvaluatedOutcome(metrics, rate >= 80 ? "合规率" + rate + "%(受控)" : "合规率" + rate + "%(需整改)");
            }
            default:
                throw new IllegalArgumentException("非法确定性评价方法: " + method);
        }
    }

    public static double toStrictFiniteDouble(String field, Object val)
    {
        if (val == null)
        {
            throw new IllegalArgumentException("缺少必要数值参数: " + field);
        }
        double d;
        if (val instanceof Number n)
        {
            d = n.doubleValue();
        }
        else
        {
            try
            {
                d = Double.parseDouble(String.valueOf(val).trim());
            }
            catch (NumberFormatException ex)
            {
                throw new IllegalArgumentException("参数格式非法（非数字）: " + field);
            }
        }
        if (!Double.isFinite(d))
        {
            throw new IllegalArgumentException("参数不能为 NaN 或 Infinity: " + field);
        }
        return d;
    }

    private static void requireRange(String field, double val, double min, double max)
    {
        if (!Double.isFinite(val) || val < min || val > max)
        {
            throw new IllegalArgumentException(
                    String.format(Locale.ROOT, "参数 %s=%s 超出合法区间 [%.3f, %.3f]", field, val, min, max)
            );
        }
    }

    private static DowGrade evalDowGrade(double v)
    {
        if (v <= 60.0) return new DowGrade("最轻（1~60）", "success");
        if (v <= 96.0) return new DowGrade("较轻（61~96）", "info");
        if (v <= 127.0) return new DowGrade("中等（97~127）", "warning");
        if (v <= 158.0) return new DowGrade("很大（128~158）", "danger");
        return new DowGrade("非常大（>158）", "danger");
    }

    private static String fmt2(double v)
    {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    public static double round2(double v)
    {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private record DowGrade(String level, String tagType) {}

    public record EvaluatedOutcome(Map<String, Object> metrics, String riskGrade) {}
}
