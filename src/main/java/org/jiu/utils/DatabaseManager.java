package org.jiu.utils;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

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
                stmt.execute("CREATE TABLE IF NOT EXISTS search_history ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "engine TEXT NOT NULL,"
                        + "raw_query TEXT NOT NULL,"
                        + "final_query TEXT,"
                        + "page INTEGER,"
                        + "searched_at TEXT DEFAULT (datetime('now','localtime')))");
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
     * 写入一条搜索记录；失败仅打印堆栈，不抛异常影响搜索流程。
     *
     * @param engine     引擎标识：fofa/hunter/daydaymap/zone0/otx/rapiddns/shodan
     * @param rawQuery   用户输入的原始语句
     * @param finalQuery 实际发给接口的完整语法，可为 null
     * @param page       页码，可为 null
     */
    public static synchronized void addSearchHistory(String engine, String rawQuery,
                                                     String finalQuery, Integer page) {
        if (connection == null) {
            return;
        }
        String sql = "INSERT INTO search_history(engine, raw_query, final_query, page) VALUES(?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, engine);
            ps.setString(2, rawQuery);
            ps.setString(3, finalQuery);
            if (page != null) {
                ps.setInt(4, page);
            } else {
                ps.setNull(4, Types.INTEGER);
            }
            ps.executeUpdate();
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }
}
