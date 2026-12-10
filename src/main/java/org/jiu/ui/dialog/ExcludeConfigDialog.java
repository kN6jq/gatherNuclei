package org.jiu.ui.dialog;

import org.jiu.utils.ExcludeUtils;
import org.jiu.utils.UIUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * 显示层排除配置对话框：两个独立标签页（域名排除 / Title 排除），一行一条规则，
 * 命中的行在结果表格中隐藏，保存后立即对所有已打开的结果标签页生效。
 */
public class ExcludeConfigDialog extends JDialog {

    private final JTextArea rulesArea = new JTextArea();
    private final JTextArea titleRulesArea = new JTextArea();
    private final JCheckBox domainEnabledBox = new JCheckBox("启用域名排除");
    private final JCheckBox titleEnabledBox = new JCheckBox("启用Title排除");
    private final JCheckBox emptyTitleBox = new JCheckBox("过滤空标题（title 为空的行）");

    public ExcludeConfigDialog(Frame owner) {
        super(owner, "排除配置", true);
        initComponents();
    }

    /**
     * 组装对话框：中部两个规则标签页（Ctrl+S 保存）、底部保存/取消按钮。
     */
    private void initComponents() {
        setLayout(new BorderLayout());
        setSize(480, 380);
        setLocationRelativeTo(getOwner());

        JTabbedPane tabbedPane = new JTabbedPane();

        // 域名排除页：域名类列包含关键字时隐藏该行
        JPanel domainPanel = new JPanel(new BorderLayout());
        JLabel domainTip = new JLabel("<html>一行一条关键字，保存后立即对所有结果标签页生效。<br>"
                + "行的域名类列（domain/URL/host）包含关键字时该行隐藏，如：edu.cn、gov.cn</html>");
        domainTip.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        JPanel domainTop = new JPanel(new BorderLayout());
        domainTop.add(domainTip, BorderLayout.CENTER);
        domainEnabledBox.setSelected(ExcludeUtils.isDomainEnabled());
        domainEnabledBox.setToolTipText("勾选后域名规则才生效；不勾选则不做显示层过滤");
        domainEnabledBox.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 10));
        domainTop.add(domainEnabledBox, BorderLayout.SOUTH);
        domainPanel.add(domainTop, BorderLayout.NORTH);
        rulesArea.setFont(UIUtils.CODE_FONT);
        rulesArea.setText(joinRules(ExcludeUtils.getRules()));
        domainPanel.add(new JScrollPane(rulesArea), BorderLayout.CENTER);
        tabbedPane.addTab("域名排除", domainPanel);

        // Title 排除页：每行一条关键字追加到查询语法，空标题由独立勾选框控制
        JPanel titlePanel = new JPanel(new BorderLayout());
        JLabel titleTip = new JLabel("<html>一行一条关键字，搜索时自动按各引擎语法追加到查询语句<br>"
                + "（fofa/daydaymap: title!=、hunter: web.title!=、zone0: title==!），<br>"
                + "如：403 Forbidden、400 Bad Request。空行会被忽略，不会产生任何规则。<br>"
                + "otx/rapiddns/shodan 无查询语法不生效；与域名排除互相独立。</html>");
        titleTip.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        JPanel titleOptions = new JPanel();
        titleOptions.setLayout(new BoxLayout(titleOptions, BoxLayout.Y_AXIS));
        titleEnabledBox.setSelected(ExcludeUtils.isTitleEnabled());
        titleEnabledBox.setToolTipText("勾选后 Title 规则才追加到查询语法；不勾选则原样搜索");
        emptyTitleBox.setSelected(ExcludeUtils.isEmptyTitleEnabled());
        emptyTitleBox.setToolTipText("勾选后追加空串比较条件，排除 title 为空的结果");
        titleOptions.setBorder(BorderFactory.createEmptyBorder(2, 6, 6, 10));
        titleOptions.add(titleEnabledBox);
        titleOptions.add(emptyTitleBox);
        JPanel titleTop = new JPanel(new BorderLayout());
        titleTop.add(titleTip, BorderLayout.CENTER);
        titleTop.add(titleOptions, BorderLayout.SOUTH);
        titlePanel.add(titleTop, BorderLayout.NORTH);
        titleRulesArea.setFont(UIUtils.CODE_FONT);
        titleRulesArea.setText(joinRules(ExcludeUtils.getTitleRules()));
        titlePanel.add(new JScrollPane(titleRulesArea), BorderLayout.CENTER);
        tabbedPane.addTab("Title 排除", titlePanel);

        add(tabbedPane, BorderLayout.CENTER);

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton saveButton = new JButton("保存");
        JButton cancelButton = new JButton("取消");
        UIUtils.stylePrimaryButton(saveButton, "保存");
        UIUtils.styleButton(cancelButton, "取消", null);

        saveButton.addActionListener(e -> saveAndClose());
        cancelButton.addActionListener(e -> dispose());
        buttonPanel.add(cancelButton);
        buttonPanel.add(saveButton);
        add(buttonPanel, BorderLayout.SOUTH);

        // Ctrl+S 快捷保存（两个编辑区均生效）
        javax.swing.InputMap inputMap = rulesArea.getInputMap(JComponent.WHEN_FOCUSED);
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "saveRules");
        rulesArea.getActionMap().put("saveRules", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                saveAndClose();
            }
        });
        javax.swing.InputMap titleInputMap = titleRulesArea.getInputMap(JComponent.WHEN_FOCUSED);
        titleInputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "saveRules");
        titleRulesArea.getActionMap().put("saveRules", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                saveAndClose();
            }
        });
    }

    /**
     * 规则列表按行拼接为文本区内容。
     */
    private static String joinRules(List<String> ruleList) {
        StringBuilder sb = new StringBuilder();
        for (String rule : ruleList) {
            sb.append(rule).append('\n');
        }
        return sb.toString();
    }

    /**
     * 按行拆分规则，空行自动忽略。
     */
    private static List<String> parseRules(String text) {
        List<String> newRules = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String rule = line.trim();
            if (!rule.isEmpty() && !newRules.contains(rule)) {
                newRules.add(rule);
            }
        }
        return newRules;
    }

    /**
     * 两类规则与三个开关一起保存并关闭对话框；空行不产生任何规则。
     */
    private void saveAndClose() {
        ExcludeUtils.setDomainEnabled(domainEnabledBox.isSelected());
        ExcludeUtils.setTitleEnabled(titleEnabledBox.isSelected());
        ExcludeUtils.setEmptyTitleEnabled(emptyTitleBox.isSelected());
        ExcludeUtils.saveRules(parseRules(rulesArea.getText()));
        ExcludeUtils.saveTitleRules(parseRules(titleRulesArea.getText()));
        dispose();
    }
}
