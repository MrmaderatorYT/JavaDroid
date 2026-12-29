package com.ccs.javadroid.debug;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppTheme;

import java.util.Collections;
import java.util.List;

/** The call stack; the frame being looked at is marked. */
public class CallStackAdapter extends RecyclerView.Adapter<CallStackAdapter.VH> {

    public interface Listener { void onFrameClicked(int index); }

    private List<DebugFrame> frames = Collections.emptyList();
    private int selected;
    private AppTheme theme;
    private Listener listener;

    public void setTheme(AppTheme theme) {
        this.theme = theme;
        notifyDataSetChanged();
    }

    public void setListener(Listener l) { this.listener = l; }

    public void show(List<DebugFrame> frames, int selected) {
        this.frames = frames;
        this.selected = selected;
        notifyDataSetChanged();
    }

    @Override public int getItemCount() { return frames.size(); }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_stack_frame, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        boolean marked = position == selected;
        h.marker.setText(marked ? "►" : " ");
        h.number.setText("#" + position);
        h.text.setText(frames.get(position).toString());
        int accent = theme != null ? theme.accent : 0xFFFFC66D;
        h.marker.setTextColor(accent);
        h.number.setTextColor(theme != null ? theme.textDim : 0xFF808080);
        h.text.setTextColor(marked ? accent : theme != null ? theme.text : 0xFFA9B7C6);
        h.itemView.setOnClickListener(v -> {
            int at = h.getBindingAdapterPosition();
            if (listener != null && at != RecyclerView.NO_POSITION) listener.onFrameClicked(at);
        });
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView marker;
        final TextView number;
        final TextView text;

        VH(View v) {
            super(v);
            marker = v.findViewById(R.id.frameMarker);
            number = v.findViewById(R.id.frameNumber);
            text = v.findViewById(R.id.frameText);
        }
    }
}
