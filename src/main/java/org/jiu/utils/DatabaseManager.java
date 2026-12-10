package org.jiu.utils;

import cn.hutool.json.JSONUtil;

import javax.swing.table.TableModel;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLite 数据库管理：运行目录下的 gatherNuclei.db，类加载时自动建库建表。
 * 单连接 + 方法级同步，规避 SQLite 多连接并发写冲突；对外提供排除规则与搜索记录的读写。
 * 初始化或读写失败仅打印堆栈并退化为无存储运行，不影响界面功能。
 */
public class DatabaseManager {

    /**
     * 数据库文件名，位于程序运行目录
     */
    private static final String DB_FILE = "gatherNuclei.db";

    private static Connection connection;

    static {
        init();
    }

    private DatabaseManager() {
        throw new AssertionError("DatabaseManager类不应该被实例化");
    }

    /**
     * 应用启动时调用，强制触发类初始化完成建库建表；
     * 否则要等第一次搜索或打开排除配置才懒加载建库。
     */
    public static synchronized void ensureInitialized() {
        // 空方法体：调用本身即触发 static 初始化
    }

    /**
     * 建立连接并创建排除规则、搜索记录两张表。
     */
    private static void init() {
        try {
            Class.forName("org.sqlite.JDBC");
            connection = DriverManager.getConnection("jdbc:sqlite:"
                    + System.getProperty("user.dir") + File.separator + DB_FILE);

            try (Statement stmt = connection.createStatement()) {
                stmt.execute("CREATE TABLE IF NOT EXISTS exclude_rule ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "rule TEXT NOT NULL UNIQUE,"
                        + "created_at TEXT DEFAULT (datetime('now','localtime')))");
                stmt.execute("CREATE TABLE IF NOT EXISTS title_exclude_rule ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "rule TEXT NOT NULL UNIQUE,"
                        + "created_at TEXT DEFAULT (datetime('now','localtime')))");
                stmt.execute("CREATE TABLE IF NOT EXISTS search_history ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "engine TEXT NOT NULL,"
                        + "raw_query TEXT NOT NULL,"
                        + "final_query TEXT,"
                        + "page INTEGER,"
                        + "searched_at TEXT DEFAULT (datetime('now','localtime')))");
                stmt.execute("CREATE TABLE IF NOT EXISTS search_result ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "history_id INTEGER,"
                        + "engine TEXT NOT NULL,"
                        + "host TEXT,"
                        + "ip TEXT,"
                        + "port TEXT,"
                        + "title TEXT,"
                        + "row_json TEXT NOT NULL,"
                        + "created_at TEXT DEFAULT (datetime('now','localtime')))");
                stmt.execute("CREATE INDEX IF NOT EXISTS idx_search_result_history ON search_result(history_id)");
            }
        } catch (Exception e) {
            e.printStackTrace();
            connection = null;
        }
    }

    /**
     * 排除规则关键字列表，按入库顺序返回；库不可用时返回空列表。
     */
    public static synchronized List<String> loadExcludeRules() {
        List<String> result = new ArrayList<>();
        if (connection == null) {
            return result;
        }
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT rule FROM exclude_rule ORDER BY id")) {
            while (rs.next()) {
                result.add(rs.getString(1));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return result;
    }

    /**
     * 整体替换排除规则：事务内先清空再插入，失败时回滚保持原数据。
     */
    public static synchronized void saveExcludeRules(List<String> newRules) {
        if (connection == null) {
            return;
        }
        try {
            connection.setAutoCommit(false);
            try (Statement stmt = connection.createStatement()) {
                stmt.executeUpdate("DELETE FROM exclude_rule");
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT OR IGNORE INTO exclude_rule(rule) VALUES(?)")) {
                for (String rule : newRules) {
                    ps.setString(1, rule);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
            e.printStackTrace();
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
            }
        }
    }

    /**
     * 加载 Title 排除规则关键字列表，按 id 升序；失败返回空列表。
     */
    public static synchronized List<String> loadTitleExcludeRules() {
        List<String> result = new ArrayList<>();
        if (connection == null) {
            return result;
        }
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT rule FROM title_exclude_rule ORDER BY id")) {
            while (rs.next()) {
                result.add(rs.getString(1));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return result;
    }

    /**
     * 整体替换 Title 排除规则：事务内先清空再插入，失败时回滚保持原数据。
     */
    public static synchronized void saveTitleExcludeRules(List<String> newRules) {
        if (connection == null) {
            return;
        }
        try {
            connection.setAutoCommit(false);
            try (Statement stmt = connection.createStatement()) {
                stmt.executeUpdate("DELETE FROM title_exclude_rule");
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT OR IGNORE INTO title_exclude_rule(rule) VALUES(?)")) {
                for (String rule : newRules) {
                    ps.setString(1, rule);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
            e.printStackTrace();
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
            }
        }
    }

    /**
     * 写入一条搜索记录并返回其自增 id，供结果行关联；失败仅打印堆栈并返回 0，不抛异常影响搜索流程。
     *
     * @param engine     引擎标识：fofa/hunter/daydaymap/zone0/otx/rapiddns/shodan
     * @param rawQuery   用户输入的原始语句
     * @param finalQuery 实际发给接口的完整语法，可为 null
     * @param page       页码，可为 null
     * @return search_history 自增 id，失败返回 0
     */
    public static synchronized long addSearchHistory(String engine, String rawQuery,
                                                     String finalQuery, Integer page) {
        if (connection == null) {
            return 0;
        }
        String sql = "INSERT INTO search_history(engine, raw_query, final_query, page) VALUES(?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, engine);
            ps.setString(2, rawQuery);
            ps.setString(3, finalQuery);
            if (page != null) {
                ps.setInt(4, page);
            } else {
                ps.setNull(4, Types.INTEGER);
            }
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return 0;
    }

    /**
     * 保存一次查询的结果行：从表格模型逐行提取常用字段（host/ip/port/title）并整行 JSON 落库，
     * 与 search_history 通过 history_id 关联；失败仅打印堆栈，不影响界面展示。
     *
     * @param historyId 关联的 search_history.id，0 表示无关联
     * @param engine    引擎标识
     * @param model     已填充结果的表格模型
     */
    public static synchronized void saveSearchResults(long historyId, String engine, TableModel model) {
        if (connection == null) {
            return;
        }
        String sql = "INSERT INTO search_result(history_id, engine, host, ip, port, title, row_json) VALUES(?,?,?,?,?,?,?)";
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                for (int row = 0; row < model.getRowCount(); row++) {
                    Map<String, Object> rowData = new LinkedHashMap<>();
                    String host = null;
                    String ip = null;
                    String port = null;
                    String title = null;
                    for (int col = 0; col < model.getColumnCount(); col++) {
                        String name = model.getColumnName(col);
                        String text = String.valueOf(model.getValueAt(row, col));
                        rowData.put(name, text);
                        String lower = name.toLowerCase();
                        if (host == null && (lower.equals("domain") || lower.equals("host")
                                || lower.equals("url") || lower.equals("hostname"))) {
                            host = text;
                        } else if (ip == null && lower.equals("ip")) {
                            ip = text;
                        } else if (port == null && lower.equals("port")) {
                            port = text;
                        } else if (title == null && (lower.equals("title") || lower.equals("web_title"))) {
                            title = text;
                        }
                    }
                    ps.setLong(1, historyId);
                    ps.setString(2, engine);
                    ps.setString(3, host);
                    ps.setString(4, ip);
                    ps.setString(5, port);
                    ps.setString(6, title);
                    ps.setString(7, JSONUtil.toJsonStr(rowData));
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
            e.printStackTrace();
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
            }
        }
    }
}
