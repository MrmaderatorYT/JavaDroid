package com.ccs.javadroid.debug;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppTheme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Watches and variables as one tree, like IntelliJ's Variables panel.
 *
 * <p>What was open stays open from one stop to the next, and values that have
 * changed since the last one stand out: that is what stepping is for.</p>
 */
public class VariablesTreeAdapter extends RecyclerView.Adapter<VariablesTreeAdapter.VH> {

    public interface Host {
        void children(DebugVariable parent, Consumer<List<DebugVariable>> then);
        void onLongPress(View row, DebugVariable variable, boolean watch);
    }

    private static final class Node {
        final DebugVariable var;
        final int depth;
        final boolean watch;
        /** Tells this place in the tree from others across stops. */
        final String path;
        List<Node> children;

        Node(DebugVariable var, int depth, boolean watch, String path) {
            this.var = var;
            this.depth = depth;
            this.watch = watch;
            this.path = path;
        }
    }

    private final Host host;
    private final List<Node> watches = new ArrayList<>();
    private final List<Node> variables = new ArrayList<>();
    private final List<Node> visible = new ArrayList<>();
    private final Set<String> open = new HashSet<>();
    private Map<String, String> before = new HashMap<>();
    private Map<String, String> now = new HashMap<>();
    private AppTheme theme;

    public VariablesTreeAdapter(Host host) { this.host = host; }

    public void setTheme(AppTheme theme) {
        this.theme = theme;
        notifyDataSetChanged();
    }

    /** The program stopped again: values from here on are compared with those so far. */
    public void nextStop() {
        before = now;
        now = new HashMap<>();
    }

    public void setVariables(List<DebugVariable> vars) { fill(variables, vars, false); }

    public void setWatches(List<DebugVariable> vars) { fill(watches, vars, true); }

    public void clear() {
        variables.clear();
        watches.clear();
        rebuild();
    }

    private void fill(List<Node> into, List<DebugVariable> vars, boolean watch) {
        into.clear();
        for (DebugVariable v : vars) into.add(new Node(v, 0, watch, (watch ? "?" : "") + v.name));
        for (Node n : into) reopen(n);
        rebuild();
    }

    private void reopen(Node n) {
        now.put(n.path, n.var.display);
        if (n.var.expandable && open.contains(n.path)) load(n);
    }

    private void load(Node n) {
        host.children(n.var, found -> {
            n.children = new ArrayList<>();
            for (DebugVariable v : found) {
                Node child = new Node(v, n.depth + 1, false, n.path + "/" + v.name);
                n.children.add(child);
                reopen(child);
            }
            rebuild();
        });
    }

    private void rebuild() {
        visible.clear();
        for (Node n : watches) add(n);
        for (Node n : variables) add(n);
        notifyDataSetChanged();
    }

    private void add(Node n) {
        visible.add(n);
        if (n.children != null && open.contains(n.path)) for (Node c : n.children) add(c);
    }

    private void toggle(Node n) {
        if (!open.remove(n.path)) {
            open.add(n.path);
            if (n.children == null) load(n);
        }
        rebuild();
    }

    @Override public int getItemCount() { return visible.size(); }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_variable, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Node n = visible.get(position);
        boolean opened = open.contains(n.path);
        StringBuilder indent = new StringBuilder();
        for (int i = 0; i < n.depth; i++) indent.append("    ");
        h.indent.setText(indent);
        h.expand.setText(!n.var.expandable ? "" : opened ? "▾" : "▸");
        h.icon.setText(n.watch ? "👁" : icon(n.var.kind));
        h.name.setText(n.var.name);
        h.colon.setText(n.var.type.isEmpty() ? "" : ": " + n.var.type);
        h.value.setText(n.var.display);
        h.itemView.setOnClickListener(n.var.expandable ? v -> toggle(n) : null);
        h.itemView.setClickable(n.var.expandable);
        h.itemView.setOnLongClickListener(v -> {
            host.onLongPress(v, n.var, n.watch);
            return true;
        });

        int text = theme != null ? theme.text : 0xFFA9B7C6;
        int dim = theme != null ? theme.textDim : 0xFF808080;
        int accent = theme != null ? theme.accent : 0xFFCC7832;
        h.expand.setTextColor(opened ? accent : text);
        h.name.setTextColor(text);
        h.colon.setTextColor(dim);
        String last = before.get(n.path);
        h.value.setTextColor(last != null && !last.equals(n.var.display) ? accent : color(n.var.kind, dim));
    }

    private int color(DebugVariable.Kind kind, int dim) {
        switch (kind) {
            case NOTE: case NULL: return dim;
            case NUMBER: case BOOLEAN: return theme != null ? theme.editorNumber : 0xFF6897BB;
            default: return theme != null ? theme.editorString : 0xFF6A8759;
        }
    }

    private static String icon(DebugVariable.Kind kind) {
        switch (kind) {
            case NULL: return "∅";
            case STRING: return "🅢";
            case NUMBER: return "🅝";
            case BOOLEAN: return "🅑";
            case CHAR: return "🅒";
            case ARRAY: return "🅐";
            case NOTE: return "";
            default: return "🅞";
        }
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView indent;
        final TextView expand;
        final TextView icon;
        final TextView name;
        final TextView colon;
        final TextView value;

        VH(View v) {
            super(v);
            indent = v.findViewById(R.id.varIndent);
            expand = v.findViewById(R.id.varExpand);
            icon = v.findViewById(R.id.varIcon);
            name = v.findViewById(R.id.varName);
            colon = v.findViewById(R.id.varColon);
            value = v.findViewById(R.id.varValue);
        }
    }
}
