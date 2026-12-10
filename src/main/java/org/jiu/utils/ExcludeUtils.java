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
 * 排除规则工具，两类规则机制不同、互相独立：
 * 域名排除（exclude_rule 表）：显示层过滤，仅在域名类列（domain/host/url/hostname）做包含匹配，
 * 隐藏结果表格中的行，不改动查询语句与表格数据模型；
 * Title 排除（title_exclude_rule 表）：查询语法层排除，搜索时按各引擎语法把规则追加到查询语句
 * （fofa/daydaymap 用 title!=、hunter 用 web.title!=、zone0 用 title==!），空标题规则映射为空串比较，
 * otx/rapiddns/shodan 无查询语法不生效。
 * 显示层过滤通过 TableRowSorter + RowFilter 实现，规则变更后可对所有已注册表格即时生效。
 */
public class ExcludeUtils {

    /**
     * 视为域名类信息的列名（小写），仅这些列参与域名排除的显示层过滤
     */
    private static final Set<String> DOMAIN_LIKE_COLUMNS =
            new HashSet<>(Arrays.asList("domain", "host", "url", "hostname"));

    /**
     * Title 排除的特殊规则：隐藏标题为空的行
     */
    public static final String EMPTY_TITLE_RULE = "(空)";

    /**
     * 已挂过滤器的结果表格注册表；弱键语义，标签页关闭后表格可自动回收
     */
    private static final Map<JTable, Boolean> REGISTERED_TABLES =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * 域名排除规则关键字列表，volatile 保证 EDT 读取时可见最新值
     */
    private static volatile List<String> rules = new ArrayList<>();

    /**
     * Title 排除规则关键字列表，volatile 保证 EDT 读取时可见最新值
     */
    private static volatile List<String> titleRules = new ArrayList<>();

    /**
     * 域名排除开关：关闭时显示层过滤不生效；每次启动默认关闭。
     */
    private static volatile boolean domainEnabled = false;

    /**
     * Title 排除开关：关闭时 Title 条件不追加到查询语法；每次启动默认关闭。
     */
    private static volatile boolean titleEnabled = false;

    /**
     * 是否排除空标题：开启时追加一条空串比较条件，与关键字规则相互独立。
     */
    private static volatile boolean emptyTitleEnabled = false;

    static {
        rules = DatabaseManager.loadExcludeRules();
        titleRules = DatabaseManager.loadTitleExcludeRules();
        // 丢弃历史数据中残留的空行规则：空串规则会命中所有行（域名排除）或误加空标题条件（Title 排除）
        rules.removeIf(rule -> rule == null || rule.trim().isEmpty());
        titleRules.removeIf(rule -> rule == null || rule.trim().isEmpty());
        // 兼容旧数据：历史版本把空标题规则以 (空) 存在规则表里，加载时转为独立开关
        if (titleRules.remove(EMPTY_TITLE_RULE)) {
            emptyTitleEnabled = true;
        }
    }

    private ExcludeUtils() {
        throw new AssertionError("ExcludeUtils类不应该被实例化");
    }

    /**
     * 设置域名排除开关（显示层过滤）：切换后立即刷新所有已注册表格的过滤器。
     */
    public static void setDomainEnabled(boolean newEnabled) {
        domainEnabled = newEnabled;
        refreshAllFilters();
    }

    /**
     * 设置 Title 排除开关（查询语法追加）：影响之后的搜索，已发出的查询不受影响。
     */
    public static void setTitleEnabled(boolean newEnabled) {
        titleEnabled = newEnabled;
    }

    /**
     * 域名排除开关当前状态。
     */
    public static boolean isDomainEnabled() {
        return domainEnabled;
    }

    /**
     * Title 排除开关当前状态。
     */
    public static boolean isTitleEnabled() {
        return titleEnabled;
    }

    /**
     * 设置是否排除空标题。
     */
    public static void setEmptyTitleEnabled(boolean newEnabled) {
        emptyTitleEnabled = newEnabled;
    }

    /**
     * 是否排除空标题。
     */
    public static boolean isEmptyTitleEnabled() {
        return emptyTitleEnabled;
    }

    /**
     * 从 SQLite 加载排除规则。
     */
    private static void loadRules() {
        rules = DatabaseManager.loadExcludeRules();
    }

    /**
     * 保存域名排除规则到 SQLite 并刷新所有已注册表格的过滤器。
     */
    public static void saveRules(List<String> newRules) {
        rules = new ArrayList<>(newRules);
        DatabaseManager.saveExcludeRules(rules);
        refreshAllFilters();
    }

    /**
     * 获取当前域名排除规则关键字列表。
     */
    public static List<String> getRules() {
        return rules;
    }

    /**
     * 保存 Title 排除关键字规则到 SQLite 并刷新所有已注册表格的过滤器；
     * 空标题由独立开关控制，不写入规则表。
     */
    public static void saveTitleRules(List<String> newRules) {
        List<String> cleaned = new ArrayList<>(newRules);
        cleaned.remove(EMPTY_TITLE_RULE);
        titleRules = cleaned;
        DatabaseManager.saveTitleExcludeRules(titleRules);
        refreshAllFilters();
    }

    /**
     * 获取当前 Title 排除规则关键字列表。
     */
    public static List<String> getTitleRules() {
        return titleRules;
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
     * 构造行过滤器：域名类列的单元格值包含任一域名规则则隐藏该行，规则为空时全部显示。
     */
    private static RowFilter<TableModel, Integer> createRowFilter() {
        return new RowFilter<TableModel, Integer>() {
            @Override
            public boolean include(Entry<? extends TableModel, ? extends Integer> entry) {
                List<String> currentRules = rules;
                if (!domainEnabled || currentRules.isEmpty()) {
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
     * 规则变更后刷新所有已注册表格的过滤器，需在 EDT 调用；域名规则为空时清除过滤恢复全量显示。
     */
    public static void refreshAllFilters() {
        boolean filterActive;
        synchronized (ExcludeUtils.class) {
            filterActive = domainEnabled && !rules.isEmpty();
        }
        synchronized (REGISTERED_TABLES) {
            for (JTable table : REGISTERED_TABLES.keySet()) {
                @SuppressWarnings("unchecked")
                TableRowSorter<TableModel> sorter = (TableRowSorter<TableModel>) table.getRowSorter();
                if (sorter != null) {
                    sorter.setRowFilter(filterActive ? createRowFilter() : null);
                }
            }
        }
    }

    /**
     * 把 Title 排除规则按引擎语法追加为查询条件：每条关键字规则生成一个排除子句，
     * 勾选了排除空标题时再追加一条空串比较子句，全部用 && 拼到原语句尾部。
     * 规则中的双引号会被清洗掉，避免破坏语法结构。
     *
     * @param query  原查询语句
     * @param engine 引擎标识：fofa/hunter/daydaymap/zone0；无查询语法的引擎（otx/rapiddns/shodan）返回原语句
     * @return 追加排除条件后的查询语句
     */
    public static String appendTitleCondition(String query, String engine) {
        List<String> currentRules = titleRules;
        boolean needEmpty = emptyTitleEnabled;
        if (!titleEnabled || query == null || (currentRules.isEmpty() && !needEmpty)) {
            return query;
        }
        // 原语句含 || 时先整体加括号，避免 && 优先级高于 || 导致排除条件只作用于最后一个分支
        StringBuilder sb = new StringBuilder();
        if (query.contains("||")) {
            sb.append('(').append(query).append(')');
        } else {
            sb.append(query);
        }
        for (String rule : currentRules) {
            String condition = buildTitleCondition(rule, engine);
            if (!condition.isEmpty()) {
                sb.append(" && ").append(condition);
            }
        }
        if (needEmpty) {
            String emptyCondition = buildTitleCondition(EMPTY_TITLE_RULE, engine);
            if (!emptyCondition.isEmpty()) {
                sb.append(" && ").append(emptyCondition);
            }
        }
        return sb.toString();
    }

    /**
     * 按引擎生成单条 Title 排除子句：fofa/daydaymap 用 title!=，hunter 用 web.title!=，
     * zone0 的标题为包含匹配、排除符用 ==!；空标题规则映射为空串比较。
     */
    private static String buildTitleCondition(String rule, String engine) {
        String field;
        String operator;
        switch (engine) {
            case "fofa":
            case "daydaymap":
                field = "title";
                operator = "!=";
                break;
            case "hunter":
                field = "web.title";
                operator = "!=";
                break;
            case "zone0":
                field = "title";
                operator = "==!";
                break;
            default:
                return "";
        }
        boolean isEmptyRule = EMPTY_TITLE_RULE.equals(rule);
        String value = isEmptyRule ? "" : rule.replace("\"", "");
        return field + operator + "\"" + value + "\"";
    }
}
