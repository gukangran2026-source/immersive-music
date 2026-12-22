// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 「令牌 → 规格」两层结构的容器。
 *
 * <h2>为什么壳层要有这两层，而不是 native 直接下发一串数字</h2>
 *
 * native 侧（`src/ui/form.cpp`）算出的是**几何**：谁在哪个像素、多宽多高。
 * 它有两条不可替代的性质：绘制与命中同源（T4 的布局树），以及跨形态的
 * 唯一事实来源。但几何里有三类信息**不该**由 native 决定：
 *
 * <ol>
 *   <li><b>主题色</b>：深浅切换、跟随时间、品牌色覆盖都发生在运行期，native
 *       只有在 rebuild 时才拿到新色板，而主题切换要求**一帧内**变色；
 *   <li><b>字号</b>：`fontScale` 是系统设置，可能在我们挂载之后才变；
 *   <li><b>动效曲线与时长</b>：无障碍的 animator scale 同样是运行期可变。
 * </ol>
 *
 * 所以 native 只给「结构和几何」，dex 侧按当前 {@link Tokens} 把它变成
 * 真实的 Material 组件。规格里的颜色/字号写的是**角色名**（`primary`），
 * 不是色值——这一条是硬约束。
 *
 * <h2>规格格式（v2）</h2>
 *
 * @verbatim
 *   panel w=520.0 h=56.0 radius=28.0 elevation=3.0 form=bar
 *     label x=16.0 y=10.0 w=120.0 h=36.0 role=body
 *     button x=200.0 y=8.0 w=48.0 h=40.0 action=play tone=filled
 *     progress x=260.0 y=26.0 w=200.0 h=4.0
 *     switch x=.. action=toggle.loop checked=true
 *     list x=.. w=.. h=.. rows=0
 *     icon x=.. action=close
 *   # 以 # 开头是注释
 * @endverbatim
 *
 * 解析器的三条纪律：
 * <ul>
 *   <li>**永不抛异常**：坏行跳过并记日志（少一个控件可以接受，抛异常会杀 UI）；
 *   <li>不认识的键/种类一律跳过：dex 与 native 允许不同步升级，只要不崩；
 *   <li>缺省值全部来自 {@link Tokens}，不写裸数字。
 * </ul>
 */
final class SpecModel {

    /** 控件种类；`Unknown` 由工厂忽略。 */
    enum Kind {
        Panel,
        Label,
        Button,
        Progress,
        Switch,
        List,
        Icon,
        Tabs,
        Tab,
        Unknown,
    }

    /** 规格里的一个控件。单位已经换算成 dp（浮点），由 factory 乘 density。 */
    static final class Item {
        final Kind kind;
        final List<String[]> props = new ArrayList<String[]>();

        Item(Kind kind) {
            this.kind = kind;
        }

        String get(String key, String def) {
            for (int i = props.size() - 1; i >= 0; i--) {
                String[] pair = props.get(i);
                if (pair[0].equals(key)) {
                    return pair[1];
                }
            }
            return def;
        }

        float getFloat(String key, float def) {
            String raw = get(key, null);
            if (raw == null) {
                return def;
            }
            try {
                return Float.parseFloat(raw.trim());
            } catch (NumberFormatException e) {
                Native.log("SpecModel: 属性 " + key + " 不是小数: " + raw);
                return def;
            }
        }

        boolean getBool(String key, boolean def) {
            String raw = get(key, null);
            if (raw == null) {
                return def;
            }
            String v = raw.trim();
            if ("true".equalsIgnoreCase(v) || "1".equals(v)) {
                return true;
            }
            if ("false".equalsIgnoreCase(v) || "0".equals(v)) {
                return false;
            }
            return def;
        }

        @Override
        public String toString() {
            return kind + "(" + props.size() + " props)";
        }
    }

    /** 整块规格：头行的面板属性 + 若干控件。 */
    static final class Panel {
        final Item header;
        final List<Item> items = new ArrayList<Item>();

        Panel(Item header) {
            this.header = header;
        }

        int count(Kind kind) {
            int n = 0;
            for (Item item : items) {
                if (item.kind == kind) {
                    n++;
                }
            }
            return n;
        }

        Item first(Kind kind) {
            for (Item item : items) {
                if (item.kind == kind) {
                    return item;
                }
            }
            return null;
        }
    }

    private SpecModel() {}

    /**
     * 解析规格文本。
     *
     * @param text native 下发的规格；null/空返回一个只有默认头行的 Panel
     * @return 永远非 null
     */
    static Panel parse(String text) {
        Item header = new Item(Kind.Panel);
        Panel panel = new Panel(header);
        if (text == null || text.length() == 0) {
            Native.log("SpecModel: 规格为空");
            return panel;
        }

        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            if (raw == null) {
                continue;
            }
            int hash = raw.indexOf('#');
            if (hash >= 0) {
                raw = raw.substring(0, hash);
            }
            String line = raw.trim();
            if (line.length() == 0) {
                continue;
            }
            Item item = parseLine(line, i);
            if (item == null) {
                continue;
            }
            if (item.kind == Kind.Panel) {
                // 头行可能重复出现（重建时），后者覆盖前者。
                header.props.clear();
                header.props.addAll(item.props);
            } else {
                panel.items.add(item);
            }
        }
        return panel;
    }

    private static Item parseLine(String line, int lineNo) {
        String[] tokens = line.split("\\s+");
        if (tokens.length == 0 || tokens[0].length() == 0) {
            return null;
        }
        Kind kind = kindOf(tokens[0]);
        if (kind == Kind.Unknown) {
            Native.log("SpecModel: 第 " + (lineNo + 1) + " 行未知种类 '" + tokens[0] + "'，跳过");
            return null;
        }
        Item item = new Item(kind);
        for (int i = 1; i < tokens.length; i++) {
            String token = tokens[i];
            int eq = token.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            item.props.add(new String[] {
                token.substring(0, eq), token.substring(eq + 1)
            });
        }
        return item;
    }

    private static Kind kindOf(String token) {
        if ("panel".equals(token)) {
            return Kind.Panel;
        }
        if ("label".equals(token) || "text".equals(token)) {
            return Kind.Label;
        }
        if ("button".equals(token) || "chip".equals(token)) {
            return Kind.Button;
        }
        if ("progress".equals(token)) {
            return Kind.Progress;
        }
        if ("switch".equals(token)) {
            return Kind.Switch;
        }
        if ("list".equals(token)) {
            return Kind.List;
        }
        if ("icon".equals(token)) {
            return Kind.Icon;
        }
        if ("tabs".equals(token)) {
            return Kind.Tabs;
        }
        if ("tab".equals(token)) {
            return Kind.Tab;
        }
        return Kind.Unknown;
    }

    /** 诊断：把规格压成一行（"panel;label;button;progress"），便于日志比对。 */
    static String describe(Panel panel) {
        if (panel == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("panel");
        for (Item item : panel.items) {
            sb.append(';').append(item.kind);
        }
        return sb.toString();
    }
}
