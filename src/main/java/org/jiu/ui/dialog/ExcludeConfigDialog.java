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
 * 显示层排除配置对话框：一行一条规则，命中的行在结果表格中隐藏。
 * 匹配范围为 domain/URL/host 等域名类列，保存后立即对所有已打开的结果标签页生效。
 */
public class ExcludeConfigDialog extends JDialog {

    private final JTextArea rulesArea = new JTextArea();

    public ExcludeConfigDialog(Frame owner) {
        super(owner, "排除配置", true);
        initComponents();
    }

    /**
     * 组装对话框：顶部规则说明、中部规则编辑区（Ctrl+S 保存）、底部保存/取消按钮。
     */
    private void initComponents() {
        setLayout(new BorderLayout());
        setSize(440, 320);
        setLocationRelativeTo(getOwner());

        JLabel tipLabel = new JLabel("<html>一行一条规则，保存后立即对所有结果标签页生效。<br>"
                + "行的域名类列（domain/URL/host）包含关键字时该行隐藏，如：edu.cn、gov.cn</html>");
        tipLabel.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        add(tipLabel, BorderLayout.NORTH);

        rulesArea.setFont(UIUtils.CODE_FONT);
        StringBuilder sb = new StringBuilder();
        for (String rule : ExcludeUtils.getRules()) {
            sb.append(rule).append('\n');
        }
        rulesArea.setText(sb.toString());
        add(new JScrollPane(rulesArea), BorderLayout.CENTER);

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

        // Ctrl+S 快捷保存
        rulesArea.registerKeyboardAction(e -> saveAndClose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_FOCUSED);
    }

    /**
     * 按行拆分规则保存并关闭对话框；空行自动忽略。
     */
    private void saveAndClose() {
        List<String> newRules = new ArrayList<>();
        for (String line : rulesArea.getText().split("\\R")) {
            String rule = line.trim();
            if (!rule.isEmpty()) {
                newRules.add(rule);
            }
        }
        ExcludeUtils.saveRules(newRules);
        dispose();
    }
}
