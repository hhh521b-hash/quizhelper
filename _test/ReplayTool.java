import com.study.quizhelper.Decision;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

/**
 * 离线回放工具：读取 diag.txt 里的 decide / commit 事件，按当前 Decision 规则重算并与线上记录比对。
 * 用途：改规则后不用上机，先用真实日志回归，确认判定没跑偏。
 *
 * 用法：java -cp _build/classes ReplayTool <diag.txt>
 */
public class ReplayTool {

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("用法：java -cp _build/classes ReplayTool <diag.txt>");
            System.exit(2);
            return;
        }
        int total = 0, mismatch = 0, skipped = 0, commits = 0, commitMismatch = 0;
        Map<String, Integer> stat = new HashMap<String, Integer>();
        String lineNo = "";
        BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(args[0]), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                String[] parts = line.split("\t");
                if (parts.length < 3) {
                    continue;
                }
                if ("commit".equals(parts[1])) {
                    Map<String, String> ck = parse(parts[2]);
                    String from = ck.get("from");
                    String found = ck.get("found");
                    String confirmed = ck.get("confirmed");
                    String to = ck.get("to");
                    if (from == null || found == null || to == null) {
                        skipped++;
                        continue;
                    }
                    int exp;
                    try {
                        exp = Decision.nextExpected(Integer.parseInt(from),
                                Integer.parseInt(found), "true".equals(confirmed));
                        if (exp != Integer.parseInt(to)) {
                            commitMismatch++;
                            System.out.println("DIFF_COMMIT " + parts[0] + " from=" + from
                                    + " found=" + found + " confirmed=" + confirmed
                                    + " recorded_to=" + to + " replay_to=" + exp);
                        }
                        commits++;
                    } catch (Exception e) {
                        skipped++;
                    }
                    continue;
                }
                if (!"decide".equals(parts[1])) {
                    continue;
                }
                Map<String, String> kv = parse(parts[2]);
                String best = kv.get("best");
                String second = kv.get("second");
                String threshold = kv.get("threshold");
                String action = kv.get("action");
                String qType = kv.get("qType");
                String aType = kv.get("aType");
                String hasAns = kv.get("hasAns");
                if (best == null || second == null || threshold == null || action == null) {
                    skipped++;
                    continue;
                }
                double b, s, t;
                try {
                    b = Double.parseDouble(best);
                    s = Double.parseDouble(second);
                    t = Double.parseDouble(threshold);
                } catch (Exception e) {
                    skipped++;
                    continue;
                }
                total++;
                lineNo = parts[0];
                Decision.Result now = Decision.decide(b, s, t,
                        "1".equals(hasAns) ? "A" : null,
                        aType == null ? "" : aType,
                        qType == null ? "" : qType);
                Integer n = stat.get(now.action);
                stat.put(now.action, n == null ? 1 : n + 1);
                if (!now.action.equals(action)) {
                    mismatch++;
                    System.out.println("DIFF " + lineNo + " recorded=" + action
                            + " replay=" + now.action + " best=" + best + " second=" + second
                            + " threshold=" + threshold + " qType=" + qType + " aType=" + aType);
                }
            }
        } finally {
            r.close();
        }
        System.out.println("回放记录数=" + total + " 不一致=" + mismatch + " 跳过=" + skipped);
        System.out.println("题号提交记录=" + commits + " 不一致=" + commitMismatch);
        System.out.println("当前规则分布：" + stat);
        if (mismatch > 0 || commitMismatch > 0) {
            System.exit(1);
        }
    }

    private static Map<String, String> parse(String detail) {
        Map<String, String> m = new HashMap<String, String>();
        String[] toks = detail.split(" ");
        for (String tok : toks) {
            int p = tok.indexOf('=');
            if (p > 0) {
                m.put(tok.substring(0, p), tok.substring(p + 1));
            }
        }
        return m;
    }
}
