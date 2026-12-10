package org.jiu.ui.searchengine;

import cn.hutool.core.codec.Base64;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import org.jiu.core.FofaCore;
import org.jiu.ui.InitUI;
import org.jiu.ui.SearchPanel;
import org.jiu.ui.component.Icons;
import org.jiu.ui.component.MultiComboBox;
import org.jiu.ui.component.PageJumpPanel;
import org.jiu.utils.TelnetUtils;
import org.jiu.utils.DatabaseManager;
import org.jiu.utils.ExcludeUtils;
import org.jiu.utils.UIUtils;
import org.jiu.utils.Utils;
import org.jiu.utils.YamlUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 持有 PageState 引用的包装类，便于在 lambda 中替换该引用。
 */
class PageStateHolder {
    PageState state;

    PageStateHolder(PageState state) {
        this.state = state;
    }
}

/**
 * FOFA 空间测绘搜索引擎面板：采集资产并以多标签页表格展示，支持字段筛选、时间范围与分页。
 */
public class FofaSearchEngine extends JPanel implements SearchEngine {
    private static JComboBox searchTypeComboBox = new JComboBox();
    private final JTextField inputField = new JTextField();
    private final JLabel statusBtn = new JLabel();
    private final String[] columnNames = {
            "#",
            "IP",
            "URL",
            "Port",
            "Title",
            "Domain",
            "ICP",
            "City"
    };
    private JButton searchBtn = new JButton("搜索");
    private MultiComboBox comboxstatus;
    private JComboBox<String> timeRangeComboBox;
    private JTabbedPane resultsTabbedPane; 
    private AtomicInteger tabCounter = new AtomicInteger(0); 
    private String fields = "ip,host,port,title,domain,icp,city,protocol,country,country_name,server,os";

    public FofaSearchEngine() {
        this.setLayout(new BorderLayout());
        initToolBar();
        initTabbedPane();
    }

    /**
     * 创建结果标签页容器并加入欢迎页。
     */
    private void initTabbedPane() {
        resultsTabbedPane = new JTabbedPane();
        InitUI.styleTabbedPane(resultsTabbedPane, false);
        add(resultsTabbedPane, BorderLayout.CENTER);
        addWelcomePanel();
    }

    /**
     * 构建欢迎页，提示用户输入 FOFA 语法发起搜索。
     */
    private void addWelcomePanel() {
        JPanel welcomePanel = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.insets = new Insets(10, 10, 10, 10);

        JLabel welcomeLabel = new JLabel("欢迎使用FOFA搜索引擎");
        welcomeLabel.setFont(new Font("Dialog", Font.BOLD, 24));
        welcomePanel.add(welcomeLabel, gbc);

        gbc.gridy++;
        JLabel instructionLabel = new JLabel("在上方工具栏中输入搜索关键词，然后按回车或点击搜索按钮");
        instructionLabel.setFont(new Font("Dialog", Font.PLAIN, 14));
        welcomePanel.add(instructionLabel, gbc);

        gbc.gridy++;
        JLabel exampleLabel = new JLabel("示例: domain=\"baidu.com\" 或 ip=\"1.1.1.1\"");
        exampleLabel.setFont(new Font("Dialog", Font.ITALIC, 12));
        exampleLabel.setForeground(Color.GRAY);
        welcomePanel.add(exampleLabel, gbc);

        resultsTabbedPane.addTab("欢迎", welcomePanel);
    }

    /**
     * 创建结果表格，设置列渲染并绑定右键菜单。
     */
    private JTable createTable() {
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
        table.getColumn("Port").setCellRenderer(centerRenderer);

        table.getColumn("#").setPreferredWidth(10);
        table.getColumn("Port").setPreferredWidth(10);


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
     * 构建顶部工具栏：搜索框、搜索类型、时间范围、字段多选、状态灯及搜索事件。
     */
    private void initToolBar() {
        JToolBar toolBar = new JToolBar();
        UIUtils.styleToolBar(toolBar);

        // 字段多选项，取值为 FOFA API 支持的返回字段
        String[] values = new String[]{
                "全选",
                // 基础信息
                "title", "domain", "icp", "city",
                // 网络信息
                "protocol", "country", "country_name", "region", "asn", "org",
                // 技术信息
                "os", "server", "product", "product_category",
                // 证书信息
                "cert", "cert.subject.cn", "cert.issuer.cn", "cert.domain", "cert.not_after",
                // 响应信息
                "banner", "header", "jarm"
        };
        comboxstatus = new MultiComboBox(values);

        UIUtils.setupSearchField(inputField, "输入FOFA搜索语法...");

        UIUtils.setupStatusLabel(statusBtn);

        searchTypeComboBox.setModel(new DefaultComboBoxModel(new String[]{"custom", "domain", "ip"}));
        UIUtils.setupComboBox(searchTypeComboBox, 100);

        // 时间范围下拉框（数据的更新时间范围）
        timeRangeComboBox = new JComboBox<>(FofaCore.TIME_RANGES.keySet().toArray(new String[0]));
        timeRangeComboBox.setSelectedItem(FofaCore.getTimeRangeLabel(Utils.fofaTimeRange));
        timeRangeComboBox.setToolTipText("限定数据的更新时间范围，语句中已写 after/before 时以语句为准");
        UIUtils.setupComboBox(timeRangeComboBox, 108);
        // 选中项持久化到配置；监听器在初始 setSelectedItem 之后注册，避免初始化即写文件
        timeRangeComboBox.addActionListener(e -> {
            Object selected = timeRangeComboBox.getSelectedItem();
            String value = FofaCore.getTimeRangeValue(selected == null ? null : selected.toString());
            Utils.fofaTimeRange = value;
            YamlUtils.modifyYaml("fofatimerange", value);
        });

        comboxstatus.setFont(UIUtils.TEXT_FONT);
        comboxstatus.setPreferredSize(new Dimension(140, UIUtils.SEARCH_INPUT_HEIGHT));

        UIUtils.setupSearchButton(searchBtn, "搜索");

        searchBtn.addActionListener(e -> search(1));

        // 回车搜索事件（仅输入框聚焦时触发，避免影响其他面板）
        inputField.registerKeyboardAction(e -> search(1),
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0, false), JComponent.WHEN_FOCUSED);

        toolBar.add(inputField);
        toolBar.add(Box.createHorizontalStrut(5));
        toolBar.add(searchBtn);
        toolBar.addSeparator();
        toolBar.add(searchTypeComboBox);
        toolBar.addSeparator();
        toolBar.add(timeRangeComboBox);
        toolBar.addSeparator();
        toolBar.add(statusBtn);
        toolBar.addSeparator();
        toolBar.add(comboxstatus);

        this.add(toolBar, BorderLayout.NORTH);
    }

    /**
     * 按搜索类型包装 domain/ip 语法并套用当前时间范围，生成最终查询语句。
     */
    private String buildSearchData(String raw) {
        int i = searchTypeComboBox.getSelectedIndex();
        String data;
        if (i == 1) {
            data = "domain=\"" + raw + "\"";
        } else if (i == 2) {
            data = "ip=\"" + raw + "\"";
        } else {
            data = raw;
        }
        return FofaCore.applyTimeRange(data, Utils.fofaTimeRange);
    }

    /**
     * 生成最终下发语法：按搜索类型与时间范围包装（raw 模式为完整语法），并追加 Title 排除条件。
     */
    private String buildFinalQuery(String searchData, boolean raw) {
        return ExcludeUtils.appendTitleCondition(raw ? searchData : buildSearchData(searchData), "fofa");
    }

    /**
     * 发起搜索：新建结果标签页，后台线程拉取数据后回到 EDT 填充表格；无结果或异常时移除空标签页。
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
     * 用指定查询语句发起搜索并新建结果标签页：raw=false 时按搜索类型与时间范围包装（搜索框常规搜索），
     * raw=true 表示语句已是完整语法（单元格「搜索该值」发起），原样使用且不改动搜索框内容。
     *
     * @param p 页码，从 1 开始
     */
    private void searchWithQuery(String searchData, int p, boolean raw) {
        // 记录搜索历史：raw 模式语句已是完整语法，否则按搜索类型与时间范围包装
        long historyId = DatabaseManager.addSearchHistory("fofa", searchData, buildFinalQuery(searchData, raw), p);
        JTable newTable = createTable();
        JScrollPane scrollPane = new JScrollPane(newTable);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);

        String tabTitle = searchData.substring(0, Math.min(searchData.length(), 20)) + (searchData.length() > 20 ? "..." : "");
        int tabNumber = tabCounter.incrementAndGet();
        tabTitle = "[" + tabNumber + "] " + tabTitle;

        final PageState pageState = new PageState();
        pageState.lastQuery[0] = searchData;
        pageState.rawQuery[0] = raw;

        JPanel contentPanel = new JPanel(new BorderLayout());

        JPanel pagingPanel = createPagingPanel(newTable, searchData, tabTitle, pageState);

        contentPanel.add(scrollPane, BorderLayout.CENTER);
        contentPanel.add(pagingPanel, BorderLayout.SOUTH);

        resultsTabbedPane.addTab(null, new JScrollPane(contentPanel)); 

        JButton closeButton = new JButton("×");
        closeButton.setFont(new Font("Dialog", Font.BOLD, 12));
        closeButton.setPreferredSize(new Dimension(20, 20));
        closeButton.setBorderPainted(false);
        closeButton.setContentAreaFilled(false);

        final JPanel tabWithCloseButton = new JPanel(new BorderLayout());
        tabWithCloseButton.add(new JLabel(tabTitle), BorderLayout.CENTER);
        tabWithCloseButton.add(closeButton, BorderLayout.EAST);

        closeButton.addActionListener(e -> {
            // 标签索引随增删变化，按组件引用动态定位当前页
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

        Object[] selectedValues = comboxstatus.getSelectedValues();
        Object[] originalArray = new Object[]{"ip", "host", "port"};
        Object[] result = new Object[]{};
        if (selectedValues.length == 0) {
            // 未勾选字段时使用的默认展示列
            result = new Object[]{"ip", "host", "port", "title", "domain", "icp", "city", "protocol", "country", "country_name", "server", "os"};
        } else {
            result = new Object[selectedValues.length + originalArray.length];
            System.arraycopy(originalArray, 0, result, 0, originalArray.length);
            System.arraycopy(selectedValues, 0, result, originalArray.length, selectedValues.length);
        }
        StringBuilder stringBuilder = new StringBuilder();
        for (Object obj : result) {
            stringBuilder.append(obj).append(",");
        }
        stringBuilder.deleteCharAt(stringBuilder.length() - 1);
        fields = stringBuilder.toString();
        // FOFA 接口要求查询语句以 Base64 编码（qbase64）传入；raw 模式下语句已是完整语法，直接使用
        String qbase64 = Base64.encode(buildFinalQuery(searchData, raw));
        new Thread(() -> {
            try {
                JSONObject responseJson = JSONUtil.parseObj(FofaCore.getData(qbase64, fields, p, 100, false));
                int sizePage = responseJson.getInt("size");
                JSONArray results = responseJson.getJSONArray("results");
                if (results != null) {
                    int currentPage = p;
                    int totalPage = (int) Math.ceil((double) sizePage / 100); 
                    SwingUtilities.invokeLater(() -> {
                        resetTableRows(results, tableModel, pagingPanel, currentPage, totalPage, sizePage, pageState);
                        DatabaseManager.saveSearchResults(historyId, "fofa", tableModel);
                    });
                } else {
                    SwingUtilities.invokeLater(() -> {
                        JOptionPane.showMessageDialog(null, responseJson.getStr("errmsg"));
                        // 移除空的标签页
                        for (int idx = 0; idx < resultsTabbedPane.getTabCount(); idx++) {
                            if (resultsTabbedPane.getTabComponentAt(idx) == tabWithCloseButton) {
                                resultsTabbedPane.removeTabAt(idx);
                                break;
                            }
                        }
                    });
                }
            } catch (Exception e) {
                JSONObject errorJson = JSONUtil.parseObj("{\"errmsg\":\"请求失败: " + e.getMessage() + "\"}");
                SwingUtilities.invokeLater(() -> {
                    JOptionPane.showMessageDialog(null, errorJson.getStr("errmsg"));
                    // 移除空的标签页
                    for (int idx = 0; idx < resultsTabbedPane.getTabCount(); idx++) {
                        if (resultsTabbedPane.getTabComponentAt(idx) == tabWithCloseButton) {
                            resultsTabbedPane.removeTabAt(idx);
                            break;
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * 创建分页面板，上一页/下一页按钮基于 pageState 触发翻页查询。
     */
    private JPanel createPagingPanel(JTable table, String searchData, String tabTitle, PageState pageState) {
        JPanel pagingPanel = new JPanel();
        pagingPanel.setLayout(new FlowLayout());

        JButton predBtn = new JButton("上一页");
        JButton nextBtn = new JButton("下一页");
        JButton pageCurrentLabel = new JButton("1");
        JButton pageTotalLabel = new JButton("总页");
        JButton sizeLabel = new JButton("总数");

        // 固定 name，供刷新结果时按名称定位这些标签按钮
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
                page -> performPagingSearch(table, pageState.lastQuery[0], page, pageState.totalPages[0], pageState.currentPage, pageState.totalPages, pagingPanel, pageState)));

        predBtn.addActionListener(e -> {
            if (pageState.currentPage[0] > 1) {
                int newPage = pageState.currentPage[0] - 1;
                performPagingSearch(table, pageState.lastQuery[0], newPage, pageState.totalPages[0], pageState.currentPage, pageState.totalPages, pagingPanel, pageState);
            }
        });

        nextBtn.addActionListener(e -> {
            if (pageState.currentPage[0] < pageState.totalPages[0]) {
                int newPage = pageState.currentPage[0] + 1;
                performPagingSearch(table, pageState.lastQuery[0], newPage, pageState.totalPages[0], pageState.currentPage, pageState.totalPages, pagingPanel, pageState);
            }
        });

        return pagingPanel;
    }

    /**
     * 翻到指定页：后台重新查询，回到 EDT 刷新表格与分页状态。
     *
     * @param page 目标页码，从 1 开始
     */
    private void performPagingSearch(JTable table, String searchData, int page, int totalPages, int[] currentPageRef, int[] totalPagesRef, JPanel pagingPanel, PageState pageState) {
        Object[] selectedValues = comboxstatus.getSelectedValues();
        Object[] originalArray = new Object[]{"ip", "host", "port"};
        Object[] result = new Object[]{};
        if (selectedValues.length == 0) {
            result = new Object[]{"ip", "host", "port", "title", "domain", "icp", "city", "protocol", "country", "country_name", "server", "os"};
        } else {
            result = new Object[selectedValues.length + originalArray.length];
            System.arraycopy(originalArray, 0, result, 0, originalArray.length);
            System.arraycopy(selectedValues, 0, result, originalArray.length, selectedValues.length);
        }
        StringBuilder stringBuilder = new StringBuilder();
        for (Object obj : result) {
            stringBuilder.append(obj).append(",");
        }
        stringBuilder.deleteCharAt(stringBuilder.length() - 1);
        String fields = stringBuilder.toString();

        // FOFA 接口要求查询语句以 Base64 编码（qbase64）传入；单元格「搜索该值」的完整语法翻页时不再包装
        String qbase64 = Base64.encode(buildFinalQuery(searchData, pageState.rawQuery[0]));
        long historyId = DatabaseManager.addSearchHistory("fofa", searchData,
                buildFinalQuery(searchData, pageState.rawQuery[0]), page);

        new Thread(() -> {
            try {
                JSONObject responseJson = JSONUtil.parseObj(FofaCore.getData(qbase64, fields, page, 100, false));
                int sizePage = responseJson.getInt("size");
                JSONArray results = responseJson.getJSONArray("results");

                if (results != null) {
                    SwingUtilities.invokeLater(() -> {
                        DefaultTableModel tableModel = (DefaultTableModel) table.getModel();
                        resetTableRowsForPaging(results, tableModel, pagingPanel, page, totalPages, sizePage, pageState, table);
                        DatabaseManager.saveSearchResults(historyId, "fofa", tableModel);
                        currentPageRef[0] = page;
                        totalPagesRef[0] = (int) Math.ceil((double) sizePage / 100);
                    });
                } else {
                    SwingUtilities.invokeLater(() -> {
                        JOptionPane.showMessageDialog(null, responseJson.getStr("errmsg"));
                    });
                }
            } catch (Exception e) {
                JSONObject errorJson = JSONUtil.parseObj("{\"errmsg\":\"请求失败: " + e.getMessage() + "\"}");
                SwingUtilities.invokeLater(() -> {
                    JOptionPane.showMessageDialog(null, errorJson.getStr("errmsg"));
                });
            }
        }).start();
    }

    /**
     * 用分页结果重建表格列与行并刷新分页标签，需在 EDT 调用。
     */
    private void resetTableRowsForPaging(JSONArray jsonArray, DefaultTableModel tableModel, JPanel pagingPanel, int currentPage, int totalPage, int sizePage, PageState pageState, JTable table) {
        tableModel.setRowCount(0);

        // 翻页前记住当前列宽，重建列模型后按列名恢复，避免用户手动调整的列宽丢失
        Map<String, Integer> columnWidths = new LinkedHashMap<>();
        for (int i = 0; i < table.getColumnCount(); i++) {
            columnWidths.put(table.getColumnName(i), table.getColumnModel().getColumn(i).getWidth());
        }

        Object[] selectedValues = comboxstatus.getSelectedValues();
        Object[] originalArray = new Object[]{"ip", "url", "port"};
        Object[] result = new Object[]{};
        if (selectedValues.length == 0) {
            result = new Object[]{"ip", "host", "port", "title", "domain", "icp", "city", "protocol", "country", "country_name", "server", "os"};
        } else {
            result = new Object[selectedValues.length + originalArray.length];
            System.arraycopy(originalArray, 0, result, 0, originalArray.length);
            System.arraycopy(selectedValues, 0, result, originalArray.length, selectedValues.length);
        }

        Object newValueId = "#";
        Object[] newArray = new Object[result.length + 1];
        newArray[0] = newValueId;
        System.arraycopy(result, 0, newArray, 1, result.length);

        tableModel.setColumnIdentifiers(newArray);

        // 按列名恢复列宽；字段多选可能变化，恢复不了的就维持默认宽度
        for (int i = 0; i < table.getColumnCount(); i++) {
            Integer width = columnWidths.get(table.getColumnName(i));
            if (width != null) {
                table.getColumnModel().getColumn(i).setPreferredWidth(width);
            }
        }

        int num = 1;
        for (Object obj : jsonArray) {
            JSONArray array = (JSONArray) obj;
            array.add(0, String.valueOf(num));
            // host 字段可能不含协议，补 http:// 以便浏览器打开
            String url = (String) array.get(2);
            if (!url.startsWith("http")) {
                array.set(2, "http://" + url);
            }
            tableModel.addRow(array.toArray());
            num++;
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
        }

        if (pageState != null) {
            pageState.currentPage[0] = currentPage;
            pageState.totalPages[0] = totalPage;
        }

        SwingUtilities.invokeLater(() -> {
            JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
            if (scrollPane != null) {
                scrollPane.getVerticalScrollBar().setValue(0);
            }
        });
    }

    /**
     * 用首次搜索的结果重建表格列与行并刷新分页标签，需在 EDT 调用。
     */
    private void resetTableRows(JSONArray jsonArray, DefaultTableModel tableModel, JPanel pagingPanel, int currentPage, int totalPage, int sizePage, PageState pageState) {
        tableModel.setRowCount(0);

        Object[] selectedValues = comboxstatus.getSelectedValues();
        Object[] originalArray = new Object[]{"ip", "url", "port"};
        Object[] result = new Object[]{};
        if (selectedValues.length == 0) {
            result = new Object[]{"ip", "host", "port", "title", "domain", "icp", "city", "protocol", "country", "country_name", "server", "os"};
        } else {
            result = new Object[selectedValues.length + originalArray.length];
            System.arraycopy(originalArray, 0, result, 0, originalArray.length);
            System.arraycopy(selectedValues, 0, result, originalArray.length, selectedValues.length);
        }

        Object newValueId = "#";
        Object[] newArray = new Object[result.length + 1];
        newArray[0] = newValueId;
        System.arraycopy(result, 0, newArray, 1, result.length);

        tableModel.setColumnIdentifiers(newArray);

        int num = 1;
        for (Object obj : jsonArray) {
            JSONArray array = (JSONArray) obj;
            array.add(0, String.valueOf(num));
            // host 字段可能不含协议，补 http:// 以便浏览器打开
            String url = (String) array.get(2);
            if (!url.startsWith("http")) {
                array.set(2, "http://" + url);
            }
            tableModel.addRow(array.toArray());
            num++;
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
     * 表格列名 -> FOFA 查询字段。结果列名即 API 返回字段名，与查询字段名不一致的在此映射
     * （如 country_name 返回字段对应 country 查询字段）。
     */
    private static final Map<String, String> COLUMN_FIELD_MAP = new LinkedHashMap<>();
    static {
        COLUMN_FIELD_MAP.put("IP", "ip");
        COLUMN_FIELD_MAP.put("URL", "host");
        COLUMN_FIELD_MAP.put("Port", "port");
        COLUMN_FIELD_MAP.put("Title", "title");
        COLUMN_FIELD_MAP.put("Domain", "domain");
        COLUMN_FIELD_MAP.put("ICP", "icp");
        COLUMN_FIELD_MAP.put("City", "city");
        COLUMN_FIELD_MAP.put("ip", "ip");
        COLUMN_FIELD_MAP.put("host", "host");
        COLUMN_FIELD_MAP.put("port", "port");
        COLUMN_FIELD_MAP.put("title", "title");
        COLUMN_FIELD_MAP.put("domain", "domain");
        COLUMN_FIELD_MAP.put("icp", "icp");
        COLUMN_FIELD_MAP.put("city", "city");
        COLUMN_FIELD_MAP.put("protocol", "protocol");
        COLUMN_FIELD_MAP.put("region", "region");
        COLUMN_FIELD_MAP.put("asn", "asn");
        COLUMN_FIELD_MAP.put("org", "org");
        COLUMN_FIELD_MAP.put("os", "os");
        COLUMN_FIELD_MAP.put("server", "server");
        COLUMN_FIELD_MAP.put("product", "product");
        COLUMN_FIELD_MAP.put("country", "country");
    }

    /**
     * 仅作为返回字段、FOFA 接口不支持作为查询条件的列，右键时不生成取值条件。
     * cert.not_after、product_category 实测查询返回 [820000] 查询语法错误。
     */
    private static final Set<String> NON_QUERYABLE_COLUMNS = new HashSet<>(Arrays.asList(
            "cert.not_after", "product_category"));

    /**
     * 港澳台在 FOFA 中属于国家代码 CN 下的特殊 region，国家名与 region 代码的对应关系。
     * 其余国家/地区直接用 country 代码列的值。
     */
    private static final Map<String, String> REGION_COUNTRY_NAMES = new LinkedHashMap<>();
    static {
        REGION_COUNTRY_NAMES.put("中国香港特别行政区", "HK");
        REGION_COUNTRY_NAMES.put("中国澳门特别行政区", "MO");
        REGION_COUNTRY_NAMES.put("中国台湾省", "TW");
        REGION_COUNTRY_NAMES.put("中国台湾", "TW");
    }

    /**
     * 把右键点中的单元格构造成 FOFA 条件；无映射列或空值返回 null，调用方据此隐藏菜单项。
     * 过滤形如 ip="1.2.3.4"，排除形如 ip!="1.2.3.4"。
     */
    private String buildCellCondition(String columnName, Object cellValue, boolean exclude) {
        if (cellValue == null || columnName == null) {
            return null;
        }
        // cert.subject.cn 等带层级字段的列名即查询字段，直接使用
        String field = columnName.contains(".") ? columnName : COLUMN_FIELD_MAP.get(columnName);
        String value = cellValue.toString().trim().replace("\"", "");
        if (field == null || value.isEmpty() || NON_QUERYABLE_COLUMNS.contains(field)) {
            return null;
        }
        if (field.equals("product")) {
            // product 返回逗号分隔的组件列表，整串查询会报 "product xxx不存在"，取第一个组件
            value = value.split(",")[0].trim();
            if (value.isEmpty()) {
                return null;
            }
        }
        if (field.equals("host")) {
            // URL 列的值带协议前缀，host 语法只取主机部分
            value = value.replaceFirst("(?i)^https?://", "");
            if (value.isEmpty()) {
                return null;
            }
        }
        return field + (exclude ? "!=" : "=") + "\"" + value + "\"";
    }

    /**
     * 构建结果表格右键菜单：过滤/排除单元格值、复制行/IP/URL、打开 URL、telnet 测试、发送到 Shodan。
     */
    private JPopupMenu createPopupMenu(JTable table, int cellRow, int cellCol) {
        JPopupMenu popupMenu = new JPopupMenu();

        // 单元格过滤/排除：把右键点中的列映射为 FOFA 查询字段后追加到搜索框
        if (cellRow >= 0 && cellRow < table.getRowCount() && cellCol >= 0 && cellCol < table.getColumnCount()) {
            String cellColumn = table.getColumnName(cellCol);
            Object cellValue = table.getValueAt(cellRow, cellCol);
            // country_name 是国家/地区中文名，FOFA 的 country 查询字段只接受国家代码：
            // 港澳台属于 country=CN 下的 region（HK/MO/TW），用 region 条件；其余国家用同行 country 代码列
            if ("country_name".equals(cellColumn)) {
                String countryName = cellValue == null ? "" : cellValue.toString().trim();
                String regionCode = REGION_COUNTRY_NAMES.get(countryName);
                if (regionCode != null) {
                    cellColumn = "region";
                    cellValue = regionCode;
                } else {
                    cellColumn = "country";
                    cellValue = null;
                    for (int i = 0; i < table.getColumnCount(); i++) {
                        if ("country".equals(table.getColumnName(i))) {
                            cellValue = table.getValueAt(cellRow, i);
                            break;
                        }
                    }
                }
            }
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

        JMenuItem openUrlItem = new JMenuItem("打开当前行url");
        openUrlItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                for (int selectedRow : selectedRows) {
                    String url = (String) table.getValueAt(selectedRow, 2);
                    try {
                        Desktop.getDesktop().browse(new URI(url));
                    } catch (IOException | URISyntaxException ioException) {
                        ioException.printStackTrace();
                    }
                }
            }
        });
        JMenuItem telnetItem = new JMenuItem("telnet端口测试");
        telnetItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                for (int selectedRow : selectedRows) {
                    String ip = (String) table.getValueAt(selectedRow, 1);
                    String port = (String) table.getValueAt(selectedRow, 3);
                    try {
                        TelnetUtils.telnet(ip, port);
                    } catch (IOException ioException) {
                        ioException.printStackTrace();
                    }
                }
            }
        });
        JMenuItem copyIpItem = new JMenuItem("复制选中行ip");
        copyIpItem.addActionListener(e -> {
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

        JMenuItem copyUrlItem = new JMenuItem("复制选中行url");
        copyUrlItem.addActionListener(e -> {
            int[] selectedRows = table.getSelectedRows();
            if (selectedRows.length == 0) {
                JOptionPane.showMessageDialog(null, "请先选择数据");
            } else {
                StringBuilder stringBuilder = new StringBuilder();
                int validCount = 0;
                for (int selectedRow : selectedRows) {
                    Object cellValue = table.getValueAt(selectedRow, 2);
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
        popupMenu.add(copyIpItem);
        popupMenu.add(copyUrlItem);
        popupMenu.add(openUrlItem);
        popupMenu.add(telnetItem);
        popupMenu.add(sendToShodanItem);
        return popupMenu;
    }

    @Override
    public String getTitle() {
        return "fofa";
    }

    @Override
    public FlatSVGIcon getIcon() {
        return Icons.create("fofa");
    }

    @Override
    public String getTips() {
        return "fofa空间搜索引擎";
    }

    /**
     * 为标签页组件绑定右键菜单（使用该语法/关闭当前/其他/所有）与左键切换选中。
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
                    // 自定义标签组件不会自动切换选中，左键需手动定位并选中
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
