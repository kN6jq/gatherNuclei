package org.jiu.utils;

import javax.swing.*;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 显示层排除规则工具：按关键字隐藏结果表格中的行，不改动查询语句与表格数据模型。
 * 规则持久化到 SQLite（exclude_rule 表），仅在域名类列（domain/host/url/hostname）
 * 的单元格值中做包含匹配，避免标题等文本列误伤。
 * 过滤通过 TableRowSorter + RowFilter 在视图层实现，规则变更后可对所有已注册表格即时生效。
 */
public class ExcludeUtils {

    /**
     * 视为域名类信息的列名（小写），仅这些列参与排除匹配
     */
    private static final Set<String> DOMAIN_LIKE_COLUMNS =
            new HashSet<>(Arrays.asList("domain", "host", "url", "hostname"));

    /**
     * 已挂过滤器的结果表格注册表；弱键语义，标签页关闭后表格可自动回收
     */
    private static final Map<JTable, Boolean> REGISTERED_TABLES =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * 排除规则关键字列表，volatile 保证 EDT 读取时可见最新值
     */
    private static volatile List<String> rules = new ArrayList<>();

    static {
        loadRules();
    }

    private ExcludeUtils() {
        throw new AssertionError("ExcludeUtils类不应该被实例化");
    }

    /**
     * 从 SQLite 加载排除规则。
     */
    private static void loadRules() {
        rules = DatabaseManager.loadExcludeRules();
    }

    /**
     * 保存排除规则到 SQLite 并刷新所有已注册表格的过滤器。
     */
    public static void saveRules(List<String> newRules) {
        rules = new ArrayList<>(newRules);
        DatabaseManager.saveExcludeRules(rules);
        refreshAllFilters();
    }

    /**
     * 获取当前排除规则关键字列表。
     */
    public static List<String> getRules() {
        return rules;
    }

    /**
     * 为结果表格挂上排除过滤器并注册到刷新列表；重复调用安全。
     */
    public static void installFilter(JTable table) {
        TableRowSorter<TableModel> sorter = new TableRowSorter<>(table.getModel());
        sorter.setRowFilter(createRowFilter());
        table.setRowSorter(sorter);
        REGISTERED_TABLES.put(table, Boolean.TRUE);
    }

    /**
     * 构造行过滤器：域名类列的单元格值包含任一规则关键字则隐藏该行，规则为空时全部显示。
     */
    private static RowFilter<TableModel, Integer> createRowFilter() {
        return new RowFilter<TableModel, Integer>() {
            @Override
            public boolean include(Entry<? extends TableModel, ? extends Integer> entry) {
                List<String> currentRules = rules;
                if (currentRules.isEmpty()) {
                    return true;
                }
                TableModel model = entry.getModel();
                for (int col = 0; col < model.getColumnCount(); col++) {
                    if (!DOMAIN_LIKE_COLUMNS.contains(model.getColumnName(col).toLowerCase())) {
                        continue;
                    }
                    Object value = entry.getValue(col);
                    if (value == null) {
                        continue;
                    }
                    String text = value.toString().toLowerCase();
                    for (String rule : currentRules) {
                        if (text.contains(rule.toLowerCase())) {
                            return false;
                        }
                    }
                }
                return true;
            }
        };
    }

    /**
     * 规则变更后刷新所有已注册表格的过滤器，需在 EDT 调用；规则为空时清除过滤恢复全量显示。
     */
    public static void refreshAllFilters() {
        synchronized (REGISTERED_TABLES) {
            for (JTable table : REGISTERED_TABLES.keySet()) {
                @SuppressWarnings("unchecked")
                TableRowSorter<TableModel> sorter = (TableRowSorter<TableModel>) table.getRowSorter();
                if (sorter != null) {
                    sorter.setRowFilter(rules.isEmpty() ? null : createRowFilter());
                }
            }
        }
    }
}
