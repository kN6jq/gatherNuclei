package org.jiu.ui.component;

import javax.swing.*;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * 页码跳转组件：页码输入框 + 跳转按钮，回车或点击均可触发；
 * 校验输入为数字且在 1 ~ 总页数范围内后回调目标页码，供各搜索引擎分页面板复用。
 */
public class PageJumpPanel extends JPanel {

    private final JTextField pageField = new JTextField(4);
    private final IntSupplier totalPages;
    private final IntConsumer jumpAction;

    /**
     * @param totalPages 总页数提供者（实时读取，翻页后自动更新）
     * @param jumpAction 跳转回调，参数为目标页码
     */
    public PageJumpPanel(IntSupplier totalPages, IntConsumer jumpAction) {
        this.totalPages = totalPages;
        this.jumpAction = jumpAction;

        pageField.setToolTipText("输入页码后回车或点击跳转");
        JButton jumpBtn = new JButton("跳转");

        add(pageField);
        add(jumpBtn);

        jumpBtn.addActionListener(e -> doJump());
        // 输入框内回车同样触发跳转
        pageField.addActionListener(e -> doJump());
    }

    /**
     * 校验输入并跳转：非法数字或超出范围时弹窗提示，不触发查询。
     */
    private void doJump() {
        String text = pageField.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        int page;
        try {
            page = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(this, "页码必须是数字");
            return;
        }
        int total = totalPages.getAsInt();
        if (total <= 0) {
            JOptionPane.showMessageDialog(this, "请先等待本次查询完成");
            return;
        }
        if (page < 1 || page > total) {
            JOptionPane.showMessageDialog(this, "页码需在 1 ~ " + total + " 之间");
            return;
        }
        pageField.setText("");
        jumpAction.accept(page);
    }
}
