package com.bg7yoz.ft8cn.log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 日志备注工具。
 */
public class QSLCommentUtil {
    private static final String MARK = "手动修改";

    /**
     * 在备注末尾追加或更新“手动修改 + 时间”标记，避免重复添加。
     */
    public static String appendManualModify(String comment) {
        return appendManualModify(comment, new Date());
    }

    public static String appendManualModify(String comment, Date time) {
        String base = comment == null ? "" : comment.trim();
        // 去掉旧的“手动修改”及其后的时间，避免重复
        base = base.replaceAll("(?:\\s*" + MARK
                + "(?:\\s+\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})?)+\\s*$", "").trim();
        String stamp = MARK + " " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(time);
        return base.isEmpty() ? stamp : base + " " + stamp;
    }
}
