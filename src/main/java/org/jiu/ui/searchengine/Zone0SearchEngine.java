package org.jiu.ui.searchengine;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import org.jiu.core.ZoneCore;
import org.jiu.ui.InitUI;
import org.jiu.ui.SearchPanel;
import org.jiu.ui.component.Icons;
import org.jiu.ui.component.PageJumpPanel;
import org.jiu.utils.DatabaseManager;
import org.jiu.utils.ExcludeUtils;
import org.jiu.utils.UIUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zone0（0zone）攻击面搜索引擎面板：支持信息系统(site)与移动端应用(apk)两类查询，多标签页展示并分页。
 */
public class Zone0SearchEngine extends JPanel implements SearchEngine {
    private static JComboBox searchTypeComboBox = new JComboBox();
    private final JTextField inputField = new JTextField();
    private final JLabel statusBtn = new JLabel();
    // 信息系统(site)搜索结果列
    private final String[] sitecolumnNames = {"#", "IP", "Port", "URL", "Title", "Component", "Service", "Protocol", "City", "Operator", "Status", "Company", "Tags"};
    // 移动端应用(apk)结果列，ID 取自 wechat_id 或 app_id
    private final String[] apkcolumnNames = {"#", "Title", "Type", "ID", "Company/Group", "Introduction"};
    private JButton searchBtn = new JButton("搜索");
    private JTabbedPane resultsTabbedPane;
    private AtomicInteger tabCounter = new AtomicInteger(0);

    public Zone0SearchEngine() {
        this.setLayout(new BorderLayout());
        initToolBar();
        initTabbedPane();
    }

    private void initTabbedPane() {
        resultsTabbedPane = new JTabbedPane();
        InitUI.styleTabbedPane(resultsTabbedPane, false);
        add(resultsTabbedPane, BorderLayout.CENTER);
        addWelcomePanel();
    }

    private JTable createTable(String[] columnNames) {
        JTable table = new JTable();
        DefaultTableModel tableModel = new DefaultTableModel() {
            @Override
            public boolean isCellEditable(int row, int column) {
                return true;
            }
        };

        tableModel.setColumnIdentifiers(columnNames);
        table.setModel(tableModel);

        JScrollPane scrollPane = new JScrollPane(table);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        DefaultTableCellRenderer centerRenderer = new DefaultTableCellRenderer();
        centerRenderer.setHorizontalAlignment(JTextField.CENTER);
        table.getColumn("#").setCellRenderer(centerRenderer);

        table.getColumn("#").setPreferredWidth(10);

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == 3) {
                    // 记录右键点中的单元格，供过滤/排除菜单项取值
                    int cellRow = table.rowAtPoint(e.getPoint());
                    int cellCol = table.columnAtPoint(e.getPoint());
                    JPopupMenu popupMenu = createPopupMenu(table, cellRow, cellCol);
                    popupMenu.show(table, e.getX(), e.getY());
                }
            }
        });

        // 挂显示层排除过滤器，规则在「设置-排除配置」维护
        ExcludeUtils.installFilter(table);

        return table;
    }

    /**
     * 信息系统(site)结果列名 -> 0zone 查询字段。Protocol 列官方语法表无对应字段，不映射。
     */
    private static final Map<String, String> SITE_COLUMN_FIELD_MAP = new LinkedHashMap<>();
    static {
        SITE_COLUMN_FIELD_MAP.put("IP", "ip");
        SITE_COLUMN_FIELD_MAP.put("Port", "port");
        SITE_COLUMN_FIELD_MAP.put("URL", "url");
        SITE_COLUMN_FIELD_MAP.put("Title", "title");
        SITE_COLUMN_FIELD_MAP.put("Component", "component");
        SITE_COLUMN_FIELD_MAP.put("Service", "service");
        SITE_COLUMN_FIELD_MAP.put("City", "city");
        SITE_COLUMN_FIELD_MAP.put("Operator", "operator");
        SITE_COLUMN_FIELD_MAP.put("Status", "status_code");
        SITE_COLUMN_FIELD_MAP.put("Company", "company");
        SITE_COLUMN_FIELD_MAP.put("Tags", "tags");
    }

    /**
     * 移动端应用(apk)结果列名 -> 0zone 查询字段。ID 列取自 wechat_id/app_id，无对应查询字段。
     */
    private static final Map<String, String> APK_COLUMN_FIELD_MAP = new LinkedHashMap<>();
    static {
        APK_COLUMN_FIELD_MAP.put("Title", "name");
        APK_COLUMN_FIELD_MAP.put("Type", "type");
        APK_COLUMN_FIELD_MAP.put("Company/Group", "company");
        APK_COLUMN_FIELD_MAP.put("Introduction", "description");
    }

    /**
     * 把右键点中的单元格构造成 0zone 条件；无映射列或空值返回 null。
     * 按搜索类型下拉框区分 site/apk 两套映射。0zone 语法：过滤 title=="x"（包含）/ ip="x"（完全相等），
     * 排除 title==!"x" / ip=!"x"，与 FOFA 的 != 写法不同。
     */
    private String buildCellCondition(String columnName, Object cellValue, boolean exclude) {
        if (cellValue == null || columnName == null) {
            return null;
        }
        // apk 列集合与 site 不同（Title/Type/ID 等），按当前搜索类型取映射
        Map<String, String> fieldMap = "移动端应用".equals(searchTypeComboBox.getSelectedItem())
                ? APK_COLUMN_FIELD_MAP : SITE_COLUMN_FIELD_MAP;
        String field = fieldMap.get(columnName);
        String value = cellValue.toString().trim().replace("\"", "");
        if (field == null || value.isEmpty()) {
            return null;
        }
        if (field.equals("tags")) {
            // tags 是多个标签用逗号拼接展示的，查询语法为包含匹配，整串拼进去匹配不到，取第一个标签
            value = value.split(",")[0].trim();
            if (value.isEmpty()) {
                return null;
            }
        }
        // ip/port/status_code/type 官方示例用完全相等（=/=!），文本字段用包含（==/==!）
        boolean exactField = field.equals("ip") || field.equals("port")
                || field.equals("status_code") || field.equals("type");
        String eq = exactField ? "=" : "==";
        String notEq = exactField ? "=!" : "==!";
        return field + (exclude ? notEq : eq) + "\"" + value + "\"";
    }

    /**
     * 构建表格右键菜单：过滤/排除单元格值、复制选中行/IP/URL，并将选中 IP 发送到 Shodan 端口扫描面板。
     */
    private JPopupMenu createPopupMenu(JTable table, int cellRow, int cellCol) {
        JPopupMenu popupMenu = new JPopupMenu();

        // 单元格过滤/排除：把右键点中的列映射为 0zone 查询字段后追加到搜索框
        if (cellRow >= 0 && cellRow < table.getRowCount() && cellCol >= 0 && cellCol < table.getColumnCount()) {
            String cellColumn = table.getColumnName(cellCol);
            Object cellValue = table.getValueAt(cellRow, cellCol);
            String filterCondition = buildCellCondition(cellColumn, cellValue, false);
            String excludeCondition = buildCellCondition(cellColumn, cellValue, true);
            if (filterCondition != null) {
                JMenuItem searchItem = new JMenuItem("搜索该值");
                searchItem.setToolTipText(filterCondition);
                searchItem.addActionListener(e -> searchWithQuery(filterCondition, 1, true));
                popupMenu.add(searchItem);

                JMenuItem filterItem = new JMenuItem("过滤该值");
                filterItem.setToolTipText(filterCondition);
                filterItem.addActionListener(e -> UIUtils.appendQueryCondition(inputField, filterCondition));
                popupMenu.add(filterItem);

                JMenuItem excludeItem = new JMenuItem("排除该值");
                excludeItem.setToolTipText(excludeCondition);
                excludeItem.addActionListener(e -> UIUtils.appendQueryCondition(inputField, excludeCondition));
                popupMenu.add(excludeItem);
                popupMenu.addSeparator();
            }
        }

        JMenuItem copyRowItem = new JMenuItem("复制当前选中行数据");
        copyRowItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                StringBuilder stringBuilder = new StringBuilder();
                int rowCount = 0;
                for (int selectedRow : selectedRows) {
                    if (rowCount > 0) {
                        stringBuilder.append("\n");
                    }
                    for (int i = 0; i < table.getColumnCount(); i++) {
                        Object cellValue = table.getValueAt(selectedRow, i);
                        if (cellValue != null) {
                            stringBuilder.append(cellValue);
                        }
                        if (i < table.getColumnCount() - 1) {
                            stringBuilder.append("\t");
                        }
                    }
                    rowCount++;
                }
                StringSelection stringSelection = new StringSelection(stringBuilder.toString());
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(stringSelection, null);
            }
        });
        JMenuItem copyRowIpItem = new JMenuItem("复制当前选中行IP");
        copyRowIpItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                StringBuilder stringBuilder = new StringBuilder();
                int validCount = 0;
                for (int selectedRow : selectedRows) {
                    Object cellValue = table.getValueAt(selectedRow, 1);
                    if (cellValue != null && !cellValue.toString().trim().isEmpty()) {
                        if (validCount > 0) {
                            stringBuilder.append("\n");
                        }
                        stringBuilder.append(cellValue);
                        validCount++;
                    }
                }
                StringSelection stringSelection = new StringSelection(stringBuilder.toString());
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(stringSelection, null);
            }
        });
        JMenuItem copyRowUrlItem = new JMenuItem("复制当前选中行URL");
        copyRowUrlItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                StringBuilder stringBuilder = new StringBuilder();
                int validCount = 0;
                for (int selectedRow : selectedRows) {
                    Object cellValue = table.getValueAt(selectedRow, 3);
                    if (cellValue != null && !cellValue.toString().trim().isEmpty()) {
                        if (validCount > 0) {
                            stringBuilder.append("\n");
                        }
                        stringBuilder.append(cellValue);
                        validCount++;
                    }
                }
                StringSelection stringSelection = new StringSelection(stringBuilder.toString());
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(stringSelection, null);
            }
        });
        JMenuItem sendToShodanItem = new JMenuItem("使用shodan扫描选中的ip");
        sendToShodanItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                Set<String> ips = new HashSet<>();
                for (int selectedRow : selectedRows) {
                    String ip = (String) table.getValueAt(selectedRow, 1);
                    ips.add(ip);
                }
                ShodanPortSearchEngine.inputArea.setText(String.join("\n", ips));
                SearchPanel.switchToShodanPort();
            }
        });


        popupMenu.add(copyRowItem);
        popupMenu.add(copyRowIpItem);
        popupMenu.add(copyRowUrlItem);
        popupMenu.add(sendToShodanItem);
        return popupMenu;
    }

    private void initToolBar() {
        JToolBar toolBar = new JToolBar();
        UIUtils.setupSearchField(inputField, "0Zone Search... & Enter");
        UIUtils.setupSearchButton(searchBtn, "搜索");
        UIUtils.setupStatusLabel(statusBtn);

        searchTypeComboBox.setModel(new DefaultComboBoxModel(new String[]{"信息系统", "移动端应用", "域名"}));
        UIUtils.setupComboBox(searchTypeComboBox, 120);

        inputField.registerKeyboardAction(e -> {
            search(1);
        }, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0, false), JComponent.WHEN_FOCUSED);

        searchBtn.addActionListener(e -> {
            search(1);
        });

        toolBar.add(inputField);
        toolBar.add(searchBtn);
        toolBar.addSeparator();
        toolBar.add(searchTypeComboBox);
        toolBar.addSeparator();
        toolBar.add(statusBtn);
        this.add(toolBar, BorderLayout.NORTH);
    }

    /**
     * 发起 Zone0 查询：将下拉框类型映射为 site/apk（域名暂不支持），新建结果标签页与分页面板，
     * 后台线程请求指定页（每页 100 条）并在 EDT 填充；异常时弹提示并移除占位标签页。
     *
     * @param p 页码，从 1 开始
     */
    private void search(int p) {
        String searchData = inputField.getText().trim();
        if (searchData.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请输入搜索内容");
            return;
        }
        searchWithQuery(searchData, p, false);
    }

    /**
     * 用指定查询语句发起 Zone0 查询并新建结果标签页：raw=false 时按搜索类型套用平台组合模板语法
     * （搜索框常规搜索），raw=true 表示语句已是完整语法（单元格「搜索该值」发起），原样使用且不改搜索框。
     *
     * @param p 页码，从 1 开始
     */
    private void searchWithQuery(String searchData, int p, boolean raw) {
        String type = searchTypeComboBox.getSelectedItem().toString();
        String input = searchData;
        String searchType;
        if ("信息系统".equals(type)) {
            searchType = "site";
        } else if ("移动端应用".equals(type)) {
            searchType = "apk";
        } else if ("域名".equals(type)) {
            searchType = "domain";
        } else {
            searchType = "site";
        }
        // 记录搜索历史：raw 模式语句已是完整语法，否则按搜索类型套用平台模板
        String historyQuery;
        if (raw) {
            historyQuery = searchData;
        } else if (searchType.equals("site")) {
            historyQuery = String.format("(company==%s)||(title==%s)||(banner==%s)||(component==%s)||(ssl_info.detail==%s)", input, input, input, input, input);
        } else {
            historyQuery = String.format("(group==%s)||(company==%s)||(title==%s)", input, input, input);
        }
        long historyId = DatabaseManager.addSearchHistory("zone0", searchData, ExcludeUtils.appendTitleCondition(historyQuery, "zone0"), p);

        if (searchType.equals("domain")) {
            JOptionPane.showMessageDialog(null, "暂不支持域名搜索,没有会员");
            return;
        }

        String[] columnNames = searchType.equals("site") ? sitecolumnNames : apkcolumnNames;
        JTable newTable = createTable(columnNames);
        JScrollPane scrollPane = new JScrollPane(newTable);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);

        String tabTitle = searchData.substring(0, Math.min(searchData.length(), 20)) + (searchData.length() > 20 ? "..." : "");
        int tabNumber = tabCounter.incrementAndGet();
        tabTitle = "[" + tabNumber + "] " + tabTitle + " - " + type;

        final PageState pageState = new PageState();
        pageState.lastQuery[0] = searchData;
        pageState.lastSearchType[0] = searchType;
        pageState.rawQuery[0] = raw;

        JPanel contentPanel = new JPanel(new BorderLayout());

        JPanel pagingPanel = createPagingPanel(newTable, searchData, tabTitle, pageState);

        contentPanel.add(scrollPane, BorderLayout.CENTER);
        contentPanel.add(pagingPanel, BorderLayout.SOUTH);

        resultsTabbedPane.addTab(null, new JScrollPane(contentPanel)); // 先占位添加，随后才能设置自定义标签组件

        JButton closeButton = new JButton("×");
        closeButton.setFont(new Font("Dialog", Font.BOLD, 12));
        closeButton.setPreferredSize(new Dimension(20, 20));
        closeButton.setBorderPainted(false);
        closeButton.setContentAreaFilled(false);

        final JPanel tabWithCloseButton = new JPanel(new BorderLayout());
        tabWithCloseButton.add(new JLabel(tabTitle), BorderLayout.CENTER);
        tabWithCloseButton.add(closeButton, BorderLayout.EAST);

        closeButton.addActionListener(e -> {
            // 标签索引随关闭操作变化，按组件引用动态查找
            for (int i = 0; i < resultsTabbedPane.getTabCount(); i++) {
                if (resultsTabbedPane.getTabComponentAt(i) == tabWithCloseButton) {
                    resultsTabbedPane.removeTabAt(i);
                    break;
                }
            }
        });

        addTabPopupMenu(tabWithCloseButton, searchData);

        resultsTabbedPane.setTabComponentAt(resultsTabbedPane.getTabCount() - 1, tabWithCloseButton);
        resultsTabbedPane.setSelectedIndex(resultsTabbedPane.getTabCount() - 1);

        DefaultTableModel tableModel = (DefaultTableModel) newTable.getModel();

        new Thread(() -> {
            try {
                JSONObject responseJson;
                if (searchType.equals("site")) {
                    // raw 模式下语句已是完整语法，直接使用，不再套模板
                    String sitedata = ExcludeUtils.appendTitleCondition(raw ? input : String.format("(company==%s)||(title==%s)||(banner==%s)||(component==%s)||(ssl_info.detail==%s)", input, input, input, input, input, input), "zone0");
                    responseJson = JSONUtil.parseObj(ZoneCore.getData(sitedata, searchType, p, 100));
                    int sizePage = Integer.parseInt(responseJson.getStr("total"));
                    int totalPage = (int) Math.ceil((double) sizePage / 100);
                    JSONArray jsonArray = responseJson.getJSONArray("data");
                    SwingUtilities.invokeLater(() -> {
                        resetTableRowsSite(jsonArray, tableModel, pagingPanel, p, totalPage, sizePage, pageState);
                        DatabaseManager.saveSearchResults(historyId, "zone0", tableModel);
                    });
                } else { // apk
                    String apkdata = ExcludeUtils.appendTitleCondition(raw ? input : String.format("(group==%s)||(company==%s)||(title==%s)", input, input, input), "zone0");
                    responseJson = JSONUtil.parseObj(ZoneCore.getData(apkdata, searchType, p, 100));
                    int sizePage = Integer.parseInt(responseJson.getStr("total"));
                    int totalPage = (int) Math.ceil((double) sizePage / 100);
                    JSONArray jsonArray = responseJson.getJSONArray("data");
                    SwingUtilities.invokeLater(() -> {
                        resetTableRowsApk(jsonArray, tableModel, pagingPanel, p, totalPage, sizePage, pageState);
                        DatabaseManager.saveSearchResults(historyId, "zone0", tableModel);
                    });
                }
            } catch (Exception e) {
                JSONObject errorJson = JSONUtil.parseObj("{\"message\":\"请求失败: " + e.getMessage() + "\"}");
                SwingUtilities.invokeLater(() -> {
                    JOptionPane.showMessageDialog(null, errorJson.getStr("message"));
                    // 请求失败，移除占位标签页
                    for (int i = 0; i < resultsTabbedPane.getTabCount(); i++) {
                        if (resultsTabbedPane.getTabComponentAt(i) == tabWithCloseButton) {
                            resultsTabbedPane.removeTabAt(i);
                            break;
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * 创建分页控件面板；页码/总页/总数按钮以固定 name 标识，供填充结果时按名查找更新。
     */
    private JPanel createPagingPanel(JTable table, String searchData, String tabTitle, PageState pageState) {
        JPanel pagingPanel = new JPanel();
        pagingPanel.setLayout(new FlowLayout());

        JButton predBtn = new JButton("上一页");
        JButton nextBtn = new JButton("下一页");
        JButton pageCurrentLabel = new JButton("1");
        JButton pageTotalLabel = new JButton("总页");
        JButton sizeLabel = new JButton("总数");

        // 固定 name 标识，供 resetTableRows 系列方法按名查找更新
        pageCurrentLabel.setName("pageCurrentLabel");
        pageTotalLabel.setName("pageTotalLabel");
        sizeLabel.setName("sizeLabel");

        predBtn.setSelected(true);
        pageCurrentLabel.setEnabled(false);
        pageCurrentLabel.setSelected(true);
        pageCurrentLabel.setToolTipText("当前页 1");
        pageTotalLabel.setToolTipText("总页 1");
        pageTotalLabel.setEnabled(false);
        pageTotalLabel.setSelected(true);
        sizeLabel.setEnabled(false);
        sizeLabel.setSelected(true);
        nextBtn.setSelected(true);

        pagingPanel.add(predBtn);
        pagingPanel.add(pageCurrentLabel);
        pagingPanel.add(pageTotalLabel);
        pagingPanel.add(sizeLabel);
        pagingPanel.add(nextBtn);

        // 指定页跳转：校验范围后直接翻页查询
        pagingPanel.add(new PageJumpPanel(() -> pageState.totalPages[0],
                page -> performPagingSearch(table, pageState.lastQuery[0], page, pageState.totalPages[0], pageState.currentPage, pageState.totalPages, pageState.lastSearchType[0], pagingPanel, pageState)));

        predBtn.addActionListener(e -> {
            if (pageState.currentPage[0] > 1) {
                int newPage = pageState.currentPage[0] - 1;
                performPagingSearch(table, pageState.lastQuery[0], newPage, pageState.totalPages[0], pageState.currentPage, pageState.totalPages, pageState.lastSearchType[0], pagingPanel, pageState);
            }
        });

        nextBtn.addActionListener(e -> {
            if (pageState.currentPage[0] < pageState.totalPages[0]) {
                int newPage = pageState.currentPage[0] + 1;
                performPagingSearch(table, pageState.lastQuery[0], newPage, pageState.totalPages[0], pageState.currentPage, pageState.totalPages, pageState.lastSearchType[0], pagingPanel, pageState);
            }
        });

        return pagingPanel;
    }

    /**
     * 翻页查询：后台线程按 searchType 请求指定页，完成后在 EDT 刷新表格与分页状态；异常仅弹提示。
     *
     * @param page       目标页码，从 1 开始
     * @param searchType 搜索类型，site 或 apk
     */
    private void performPagingSearch(JTable table, String searchData, int page, int totalPages, int[] currentPageRef, int[] totalPagesRef, String searchType, JPanel pagingPanel, PageState pageState) {
        String input = searchData;
        // 记录搜索历史：raw 标签页直接用原语句，否则按搜索类型套用平台模板
        String historyQuery = ExcludeUtils.appendTitleCondition(pageState.rawQuery[0] ? input
                : (searchType.equals("site")
                        ? String.format("(company==%s)||(title==%s)||(banner==%s)||(component==%s)||(ssl_info.detail==%s)", input, input, input, input, input)
                        : String.format("(group==%s)||(company==%s)||(title==%s)", input, input, input)), "zone0");
        long historyId = DatabaseManager.addSearchHistory("zone0", searchData, historyQuery, page);
        new Thread(() -> {
            try {
                JSONObject responseJson;
                if (searchType.equals("site")) {
                    String sitedata = ExcludeUtils.appendTitleCondition(pageState.rawQuery[0] ? input : String.format("(company==%s)||(title==%s)||(banner==%s)||(component==%s)||(ssl_info.detail==%s)", input, input, input, input, input, input), "zone0");
                    responseJson = JSONUtil.parseObj(ZoneCore.getData(sitedata, searchType, page, 100));
                    int sizePage = Integer.parseInt(responseJson.getStr("total"));
                    int totalPage = (int) Math.ceil((double) sizePage / 100);
                    JSONArray jsonArray = responseJson.getJSONArray("data");
                    SwingUtilities.invokeLater(() -> {
                        DefaultTableModel tableModel = (DefaultTableModel) table.getModel();
                        resetTableRowsSiteForPaging(jsonArray, tableModel, pagingPanel, page, totalPage, sizePage, pageState, table);
                        DatabaseManager.saveSearchResults(historyId, "zone0", tableModel);
                        currentPageRef[0] = page;
                        totalPagesRef[0] = totalPage;
                    });
                } else { // apk
                    String apkdata = ExcludeUtils.appendTitleCondition(pageState.rawQuery[0] ? input : String.format("(group==%s)||(company==%s)||(title==%s)", input, input, input), "zone0");
                    responseJson = JSONUtil.parseObj(ZoneCore.getData(apkdata, searchType, page, 100));
                    int sizePage = Integer.parseInt(responseJson.getStr("total"));
                    int totalPage = (int) Math.ceil((double) sizePage / 100);
                    JSONArray jsonArray = responseJson.getJSONArray("data");
                    SwingUtilities.invokeLater(() -> {
                        DefaultTableModel tableModel = (DefaultTableModel) table.getModel();
                        resetTableRowsApkForPaging(jsonArray, tableModel, pagingPanel, page, totalPage, sizePage, pageState, table);
                        DatabaseManager.saveSearchResults(historyId, "zone0", tableModel);
                        currentPageRef[0] = page;
                        totalPagesRef[0] = totalPage;
                    });
                }
            } catch (Exception e) {
                JSONObject errorJson = JSONUtil.parseObj("{\"message\":\"请求失败: " + e.getMessage() + "\"}");
                SwingUtilities.invokeLater(() -> {
                    JOptionPane.showMessageDialog(null, errorJson.getStr("message"));
                });
            }
        }).start();
    }

    /**
     * 填充信息系统(site)结果：重建表格行、更新分页按钮显示与 pageState。
     */
    private void resetTableRowsSite(JSONArray jsonArray, DefaultTableModel tableModel, JPanel pagingPanel, int currentPage, int totalPage, int sizePage, PageState pageState) {
        tableModel.setRowCount(0);
        for (int i = 0; i < jsonArray.size(); i++) {
            JSONObject jsonObject = jsonArray.getJSONObject(i);
            String ip = jsonObject.getStr("ip");
            String port = jsonObject.getStr("port");
            String url = jsonObject.getStr("url");
            String title = jsonObject.getStr("title");
            String city = jsonObject.getStr("city");
            String operator = jsonObject.getStr("operator");
            String component = jsonObject.getStr("component");
            String service = jsonObject.getStr("service");
            String protocol = jsonObject.getStr("protocol");
            String statusCode = jsonObject.getStr("status_code");
            // company 原始格式形如 ["111"]，去掉首尾各 2 个字符取出内容
            String company = jsonObject.getStr("company");
            if (company != null && company.length() > 4) {
                company = company.substring(2, company.length() - 2);
            }
            JSONArray tags = jsonObject.getJSONArray("tags");
            StringBuilder tag = new StringBuilder();
            if (tags != null) {
                for (int j = 0; j < tags.size(); j++) {
                    tag.append(tags.getStr(j)).append(",");
                }
                if (tag.length() > 0) {
                    tag.deleteCharAt(tag.length() - 1);
                }
            }
            tableModel.addRow(new Object[]{i + 1, ip, port, url, title, component, service, protocol, city, operator, statusCode, company, tag.toString()});
        }

        Component[] components = pagingPanel.getComponents();
        JButton pageCurrentLabel = null;
        JButton pageTotalLabel = null;
        JButton sizeLabel = null;

        for (Component comp : components) {
            if (comp instanceof JButton) {
                JButton btn = (JButton) comp;
                String name = btn.getName();
                if (name != null) {
                    if (name.equals("pageCurrentLabel")) {
                        pageCurrentLabel = btn;
                    } else if (name.equals("pageTotalLabel")) {
                        pageTotalLabel = btn;
                    } else if (name.equals("sizeLabel")) {
                        sizeLabel = btn;
                    }
                }
            }
        }

        if (pageCurrentLabel != null) {
            pageCurrentLabel.setText(String.valueOf(currentPage));
            pageCurrentLabel.setToolTipText("当前页 " + currentPage);
        }
        if (pageTotalLabel != null) {
            pageTotalLabel.setText(String.valueOf(totalPage));
            pageTotalLabel.setToolTipText("总页 " + totalPage);
        }
        if (sizeLabel != null) {
            sizeLabel.setText(String.valueOf(sizePage));
            sizeLabel.setToolTipText("总数 " + sizePage);

            if (pageState != null) {
                pageState.currentPage[0] = currentPage;
                pageState.totalPages[0] = totalPage;
            }
        }

        if (pageState != null) {
            pageState.currentPage[0] = currentPage;
            pageState.totalPages[0] = totalPage;
        }
    }

    /**
     * 填充移动端应用(apk)结果：重建表格行、更新分页按钮显示与 pageState。
     */
    private void resetTableRowsApk(JSONArray jsonArray, DefaultTableModel tableModel, JPanel pagingPanel, int currentPage, int totalPage, int sizePage, PageState pageState) {
        tableModel.setRowCount(0);
        for (int i = 0; i < jsonArray.size(); i++) {
            JSONObject jsonObject = jsonArray.getJSONObject(i);
            String title = jsonObject.getStr("title");
            String type = jsonObject.getStr("type");
            String company = jsonObject.getStr("company");
            String group = jsonObject.getStr("group");

            // 合并 company 与 group，两者相同则不重复显示
            String companyGroup = "";
            if (company != null && !company.isEmpty()) {
                companyGroup = company;
            }
            if (group != null && !group.isEmpty() && !group.equals(company)) {
                if (!companyGroup.isEmpty()) {
                    companyGroup += " / ";
                }
                companyGroup += group;
            }

            JSONObject msgObj = jsonObject.getJSONObject("msg");
            String id = "";
            String introduction = "";

            if (msgObj != null) {
                // ID 字段随类型变化：微信系取 wechat_id（缺失时回退 wechat_fakeid），iOS/Android 取 app_id
                if ("微信公众号".equals(type) || "微信小程序".equals(type)) {
                    id = msgObj.getStr("wechat_id");
                    if (id == null || id.isEmpty()) {
                        id = msgObj.getStr("wechat_fakeid");
                    }
                } else if ("iOS".equals(type) || "Android".equals(type)) {
                    id = msgObj.getStr("app_id");
                }

                introduction = msgObj.getStr("introduction");
            }

            tableModel.addRow(new Object[]{i + 1, title, type, id, companyGroup, introduction});
        }

        Component[] components = pagingPanel.getComponents();
        JButton pageCurrentLabel = null;
        JButton pageTotalLabel = null;
        JButton sizeLabel = null;

        for (Component comp : components) {
            if (comp instanceof JButton) {
                JButton btn = (JButton) comp;
                String name = btn.getName();
                if (name != null) {
                    if (name.equals("pageCurrentLabel")) {
                        pageCurrentLabel = btn;
                    } else if (name.equals("pageTotalLabel")) {
                        pageTotalLabel = btn;
                    } else if (name.equals("sizeLabel")) {
                        sizeLabel = btn;
                    }
                }
            }
        }

        if (pageCurrentLabel != null) {
            pageCurrentLabel.setText(String.valueOf(currentPage));
            pageCurrentLabel.setToolTipText("当前页 " + currentPage);
        }
        if (pageTotalLabel != null) {
            pageTotalLabel.setText(String.valueOf(totalPage));
            pageTotalLabel.setToolTipText("总页 " + totalPage);
        }
        if (sizeLabel != null) {
            sizeLabel.setText(String.valueOf(sizePage));
            sizeLabel.setToolTipText("总数 " + sizePage);

            if (pageState != null) {
                pageState.currentPage[0] = currentPage;
                pageState.totalPages[0] = totalPage;
            }
        }

        if (pageState != null) {
            pageState.currentPage[0] = currentPage;
            pageState.totalPages[0] = totalPage;
        }
    }

    /**
     * 翻页填充信息系统(site)结果：重建表格行、更新分页按钮与 pageState，并滚动到顶部。
     */
    private void resetTableRowsSiteForPaging(JSONArray jsonArray, DefaultTableModel tableModel, JPanel pagingPanel, int currentPage, int totalPage, int sizePage, PageState pageState, JTable table) {
        tableModel.setRowCount(0);
        for (int i = 0; i < jsonArray.size(); i++) {
            JSONObject jsonObject = jsonArray.getJSONObject(i);
            String ip = jsonObject.getStr("ip");
            String port = jsonObject.getStr("port");
            String url = jsonObject.getStr("url");
            String title = jsonObject.getStr("title");
            String city = jsonObject.getStr("city");
            String operator = jsonObject.getStr("operator");
            String component = jsonObject.getStr("component");
            String service = jsonObject.getStr("service");
            String protocol = jsonObject.getStr("protocol");
            String statusCode = jsonObject.getStr("status_code");
            // company 原始格式形如 ["111"]，去掉首尾各 2 个字符取出内容
            String company = jsonObject.getStr("company");
            if (company != null && company.length() > 4) {
                company = company.substring(2, company.length() - 2);
            }
            JSONArray tags = jsonObject.getJSONArray("tags");
            StringBuilder tag = new StringBuilder();
            if (tags != null) {
                for (int j = 0; j < tags.size(); j++) {
                    tag.append(tags.getStr(j)).append(",");
                }
                if (tag.length() > 0) {
                    tag.deleteCharAt(tag.length() - 1);
                }
            }
            tableModel.addRow(new Object[]{i + 1, ip, port, url, title, component, service, protocol, city, operator, statusCode, company, tag.toString()});
        }

        Component[] components = pagingPanel.getComponents();
        JButton pageCurrentLabel = null;
        JButton pageTotalLabel = null;
        JButton sizeLabel = null;

        for (Component comp : components) {
            if (comp instanceof JButton) {
                JButton btn = (JButton) comp;
                String name = btn.getName();
                if (name != null) {
                    if (name.equals("pageCurrentLabel")) {
                        pageCurrentLabel = btn;
                    } else if (name.equals("pageTotalLabel")) {
                        pageTotalLabel = btn;
                    } else if (name.equals("sizeLabel")) {
                        sizeLabel = btn;
                    }
                }
            }
        }

        if (pageCurrentLabel != null) {
            pageCurrentLabel.setText(String.valueOf(currentPage));
            pageCurrentLabel.setToolTipText("当前页 " + currentPage);
        }
        if (pageTotalLabel != null) {
            pageTotalLabel.setText(String.valueOf(totalPage));
            pageTotalLabel.setToolTipText("总页 " + totalPage);
        }
        if (sizeLabel != null) {
            sizeLabel.setText(String.valueOf(sizePage));
            sizeLabel.setToolTipText("总数 " + sizePage);

            if (pageState != null) {
                pageState.currentPage[0] = currentPage;
                pageState.totalPages[0] = totalPage;
            }
        }

        SwingUtilities.invokeLater(() -> {
            JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
            if (scrollPane != null) {
                scrollPane.getVerticalScrollBar().setValue(0);
            }
        });
    }

    /**
     * 翻页填充移动端应用(apk)结果：重建表格行、更新分页按钮与 pageState，并滚动到顶部。
     */
    private void resetTableRowsApkForPaging(JSONArray jsonArray, DefaultTableModel tableModel, JPanel pagingPanel, int currentPage, int totalPage, int sizePage, PageState pageState, JTable table) {
        tableModel.setRowCount(0);
        for (int i = 0; i < jsonArray.size(); i++) {
            JSONObject jsonObject = jsonArray.getJSONObject(i);
            String title = jsonObject.getStr("title");
            String type = jsonObject.getStr("type");
            String company = jsonObject.getStr("company");
            String group = jsonObject.getStr("group");

            // 合并 company 与 group，两者相同则不重复显示
            String companyGroup = "";
            if (company != null && !company.isEmpty()) {
                companyGroup = company;
            }
            if (group != null && !group.isEmpty() && !group.equals(company)) {
                if (!companyGroup.isEmpty()) {
                    companyGroup += " / ";
                }
                companyGroup += group;
            }

            JSONObject msgObj = jsonObject.getJSONObject("msg");
            String id = "";
            String introduction = "";

            if (msgObj != null) {
                // ID 字段随类型变化：微信系取 wechat_id（缺失时回退 wechat_fakeid），iOS/Android 取 app_id
                if ("微信公众号".equals(type) || "微信小程序".equals(type)) {
                    id = msgObj.getStr("wechat_id");
                    if (id == null || id.isEmpty()) {
                        id = msgObj.getStr("wechat_fakeid");
                    }
                } else if ("iOS".equals(type) || "Android".equals(type)) {
                    id = msgObj.getStr("app_id");
                }

                introduction = msgObj.getStr("introduction");
            }

            tableModel.addRow(new Object[]{i + 1, title, type, id, companyGroup, introduction});
        }

        Component[] components = pagingPanel.getComponents();
        JButton pageCurrentLabel = null;
        JButton pageTotalLabel = null;
        JButton sizeLabel = null;

        for (Component comp : components) {
            if (comp instanceof JButton) {
                JButton btn = (JButton) comp;
                String name = btn.getName();
                if (name != null) {
                    if (name.equals("pageCurrentLabel")) {
                        pageCurrentLabel = btn;
                    } else if (name.equals("pageTotalLabel")) {
                        pageTotalLabel = btn;
                    } else if (name.equals("sizeLabel")) {
                        sizeLabel = btn;
                    }
                }
            }
        }

        if (pageCurrentLabel != null) {
            pageCurrentLabel.setText(String.valueOf(currentPage));
            pageCurrentLabel.setToolTipText("当前页 " + currentPage);
        }
        if (pageTotalLabel != null) {
            pageTotalLabel.setText(String.valueOf(totalPage));
            pageTotalLabel.setToolTipText("总页 " + totalPage);
        }
        if (sizeLabel != null) {
            sizeLabel.setText(String.valueOf(sizePage));
            sizeLabel.setToolTipText("总数 " + sizePage);

            if (pageState != null) {
                pageState.currentPage[0] = currentPage;
                pageState.totalPages[0] = totalPage;
            }
        }

        SwingUtilities.invokeLater(() -> {
            JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
            if (scrollPane != null) {
                scrollPane.getVerticalScrollBar().setValue(0);
            }
        });
    }


    private void addWelcomePanel() {
        JPanel welcomePanel = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.insets = new Insets(10, 10, 10, 10);

        JLabel welcomeLabel = new JLabel("欢迎使用搜索引擎");
        welcomeLabel.setFont(new Font("Dialog", Font.BOLD, 24));
        welcomePanel.add(welcomeLabel, gbc);

        gbc.gridy++;
        JLabel instructionLabel = new JLabel("在上方工具栏中输入搜索关键词，然后按回车或点击搜索按钮");
        instructionLabel.setFont(new Font("Dialog", Font.PLAIN, 14));
        welcomePanel.add(instructionLabel, gbc);

        gbc.gridy++;
        JLabel exampleLabel = new JLabel("示例: 输入域名或关键词");
        exampleLabel.setFont(new Font("Dialog", Font.ITALIC, 12));
        exampleLabel.setForeground(Color.GRAY);
        welcomePanel.add(exampleLabel, gbc);

        resultsTabbedPane.addTab("欢迎", welcomePanel);
    }

    @Override
    public String getTitle() {
        return "0zone";
    }

    @Override
    public FlatSVGIcon getIcon() {
        return Icons.create("zone0");
    }

    @Override
    public String getTips() {
        return "Zone0攻击面搜索引擎";
    }

    /**
     * 为标签页组件绑定右键菜单（使用该语法/关闭当前/其他/所有）及左键切换选中。
     */
    private void addTabPopupMenu(JPanel tabComponent, String query) {
        JPopupMenu popupMenu = new JPopupMenu();

        JMenuItem useQueryItem = new JMenuItem("使用该语法");
        useQueryItem.setToolTipText("将该标签页的查询语法回填到搜索框");
        useQueryItem.addActionListener(e -> {
            inputField.setText(query);
            inputField.requestFocusInWindow();
        });

        JMenuItem copyQueryItem = new JMenuItem("复制该语法");
        copyQueryItem.setToolTipText("复制该标签页的查询语法到剪贴板");
        copyQueryItem.addActionListener(e -> UIUtils.copyToClipboard(query));

        JMenuItem closeCurrentItem = new JMenuItem("关闭当前");
        closeCurrentItem.addActionListener(e -> {
            for (int i = 0; i < resultsTabbedPane.getTabCount(); i++) {
                if (resultsTabbedPane.getTabComponentAt(i) == tabComponent) {
                    resultsTabbedPane.removeTabAt(i);
                    break;
                }
            }
        });

        JMenuItem closeOthersItem = new JMenuItem("关闭其他");
        closeOthersItem.addActionListener(e -> {
            // 从后向前遍历，避免索引变化问题
            for (int i = resultsTabbedPane.getTabCount() - 1; i >= 0; i--) {
                if (resultsTabbedPane.getTabComponentAt(i) != tabComponent) {
                    resultsTabbedPane.removeTabAt(i);
                }
            }
        });

        JMenuItem closeAllItem = new JMenuItem("关闭所有");
        closeAllItem.addActionListener(e -> {
            resultsTabbedPane.removeAll();
        });

        popupMenu.add(useQueryItem);
        popupMenu.add(copyQueryItem);
        popupMenu.addSeparator();
        popupMenu.add(closeCurrentItem);
        popupMenu.add(closeOthersItem);
        popupMenu.addSeparator();
        popupMenu.add(closeAllItem);

        tabComponent.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    popupMenu.show(e.getComponent(), e.getX(), e.getY());
                } else if (e.getButton() == MouseEvent.BUTTON1) {
                    // 自定义标签组件不会自动选中，左键点击时手动切换到对应页
                    for (int i = 0; i < resultsTabbedPane.getTabCount(); i++) {
                        if (resultsTabbedPane.getTabComponentAt(i) == tabComponent) {
                            resultsTabbedPane.setSelectedIndex(i);
                            break;
                        }
                    }
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    popupMenu.show(e.getComponent(), e.getX(), e.getY());
                }
            }
        });
    }
}
