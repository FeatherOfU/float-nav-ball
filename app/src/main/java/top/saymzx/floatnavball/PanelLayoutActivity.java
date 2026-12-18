package top.saymzx.floatnavball;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import top.saymzx.floatnavball.databinding.ActivityPanelLayoutBinding;

/** 面板布局与快捷选项页：单列=拖动排序列表；双列=固定 8 格点选（空格即无快键）。 */
public class PanelLayoutActivity extends AppCompatActivity {

    private static final int MAX_QUICK = 8;

    private ActivityPanelLayoutBinding binding;
    private final List<String> items = new ArrayList<>(); // 单列：实际绑定；双列：固定 8 项（含 A_NONE 空格）
    private boolean dual;
    private ItemAdapter adapter;
    private ItemTouchHelper itemTouchHelper;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityPanelLayoutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setTitle(R.string.panel_layout_title);

        dual = Prefs.getPanelColumns(this) == 2;
        binding.toggleColumns.check(dual ? R.id.btnDual : R.id.btnSingle);
        binding.btnSingle.setOnClickListener(v -> switchMode(false));
        binding.btnDual.setOnClickListener(v -> switchMode(true));

        loadItems();
        adapter = new ItemAdapter();
        applyLayoutManager();

        itemTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                0, 0) {
            @Override
            public int getDragDirs(RecyclerView rv, RecyclerView.ViewHolder vh) {
                // 双列网格四向可拖；单列线性列表只上下
                return dual ? (ItemTouchHelper.UP | ItemTouchHelper.DOWN
                        | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT)
                        : (ItemTouchHelper.UP | ItemTouchHelper.DOWN);
            }
            @Override
            public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int a = from.getAdapterPosition(), b = to.getAdapterPosition();
                if (a < 0 || b < 0) return false;
                String tmp = items.get(a);
                items.set(a, items.get(b));
                items.set(b, tmp);
                adapter.notifyItemMoved(a, b);
                persist();
                return true;
            }
            @Override public void onSwiped(RecyclerView.ViewHolder vh, int dir) {}
        });
        itemTouchHelper.attachToRecyclerView(binding.quickRecycler);

        binding.btnAddQuick.setOnClickListener(v -> {
            if (dual) {
                Toast.makeText(this, R.string.panel_quick_dual_hint, Toast.LENGTH_SHORT).show();
                return;
            }
            if (items.size() >= MAX_QUICK) {
                Toast.makeText(this, getString(R.string.panel_quick_max, MAX_QUICK),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            pickActionInto(-1);
        });

        binding.btnResetQuick.setOnClickListener(v -> {
            Prefs.resetPanelQuick(this);
            loadItems();
            adapter.notifyDataSetChanged();
            Toast.makeText(this, R.string.gesture_reset_done, Toast.LENGTH_SHORT).show();
        });
    }

    /** 切换单/双列：把 items 在「实际列表」和「固定 8 格（含空格）」之间转换。 */
    private void switchMode(boolean toDual) {
        if (dual == toDual) return;
        dual = toDual;
        Prefs.setPanelColumns(this, dual ? 2 : 1);
        binding.toggleColumns.check(dual ? R.id.btnDual : R.id.btnSingle);
        loadItems();
        applyLayoutManager();
        adapter.notifyDataSetChanged();
    }

    private void applyLayoutManager() {
        if (dual) {
            binding.quickRecycler.setLayoutManager(new GridLayoutManager(this, 2));
        } else {
            binding.quickRecycler.setLayoutManager(new LinearLayoutManager(this));
        }
        // 双列：点格子即添加，底部「添加快键」按钮隐藏；单列：保留按钮
        binding.btnAddQuick.setVisibility(dual ? View.GONE : View.VISIBLE);
        binding.quickRecycler.setAdapter(adapter);
    }

    /** 单列读实际绑定；双列读实际绑定后补空格到 8 项。 */
    private void loadItems() {
        items.clear();
        String csv = Prefs.getPanelQuick(this);
        for (String s : csv.split(",")) {
            s = s.trim();
            if (!s.isEmpty()) items.add(s);
        }
        if (dual) {
            while (items.size() < MAX_QUICK) items.add(ActionRegistry.A_NONE); // 空格
        }
    }

    /** 单列写全部；双列跳过空格。 */
    private void persist() {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (s == null || s.isEmpty() || ActionRegistry.A_NONE.equals(s)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        Prefs.setPanelQuick(this, sb.toString());
    }

    private void pickActionInto(final int pos) {
        ActionPicker.show(this, pos >= 0 ? items.get(pos) : "", binding2 -> {
            if (pos < 0) {
                items.add(binding2);
                adapter.notifyItemInserted(items.size() - 1);
            } else {
                items.set(pos, binding2);
                adapter.notifyItemChanged(pos);
            }
            persist();
        });
    }

    private class ItemAdapter extends RecyclerView.Adapter<ItemAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            TextView handle, label, delete;
            ImageView icon;
            VH(View v) {
                super(v);
                handle = v.findViewById(R.id.menuItemHandle);
                icon = v.findViewById(R.id.menuItemIcon);
                label = v.findViewById(R.id.menuItemLabel);
                delete = v.findViewById(R.id.menuItemDelete);
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            int layout = dual ? R.layout.item_quick_cell : R.layout.item_menu_action;
            View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
            return new VH(v);
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            final int p = pos;
            String binding = items.get(pos);
            boolean empty = ActionRegistry.A_NONE.equals(binding);
            if (dual) {
                // 双列格子：空格显示「+」，已绑显示图标+名字；点格子选动作，长按/无（不拖动）
                if (empty) {
                    h.icon.setImageResource(R.drawable.ic_add);
                    h.icon.setColorFilter(androidx.core.content.ContextCompat.getColor(
                            PanelLayoutActivity.this, R.color.text_tertiary));
                    h.label.setText(R.string.panel_quick_add);
                } else {
                    h.icon.setImageDrawable(ActionRegistry.iconDrawable(PanelLayoutActivity.this, binding));
                    h.icon.setColorFilter(ActionRegistry.A_LAUNCH_APP.equals(ActionRegistry.actionIdOf(binding))
                            ? null
                            : androidx.core.content.ContextCompat.getColor(
                                    PanelLayoutActivity.this, R.color.text_primary));
                    h.label.setText(ActionRegistry.name(PanelLayoutActivity.this, binding));
                }
                h.itemView.setOnClickListener(v -> pickActionInto(p));
            } else {
                // 单列：图标+名字+移除，点整行换动作，右侧移除
                h.icon.setImageDrawable(ActionRegistry.iconDrawable(PanelLayoutActivity.this, binding));
                h.icon.setColorFilter(ActionRegistry.A_LAUNCH_APP.equals(ActionRegistry.actionIdOf(binding))
                        ? null
                        : androidx.core.content.ContextCompat.getColor(
                                PanelLayoutActivity.this, R.color.text_primary));
                h.label.setText(ActionRegistry.name(PanelLayoutActivity.this, binding));
                h.itemView.setOnClickListener(v -> pickActionInto(p));
                h.delete.setOnClickListener(v -> {
                    items.remove(p);
                    adapter.notifyItemRemoved(p);
                    persist();
                });
            }
        }

        @Override public int getItemCount() { return items.size(); }
    }
}
