package top.saymzx.floatnavball;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import top.saymzx.floatnavball.databinding.ActivityMenuCustomBinding;

/** 菜单自定义页：增删菜单项、换动作、拖拽排序、恢复默认。 */
public class MenuCustomActivity extends AppCompatActivity {

    private ActivityMenuCustomBinding binding;
    private final List<String> items = new ArrayList<>();
    private ItemAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMenuCustomBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setTitle(R.string.menu_custom_title);

        loadItems();
        adapter = new ItemAdapter();
        binding.menuRecycler.setLayoutManager(new LinearLayoutManager(this));
        binding.menuRecycler.setAdapter(adapter);

        ItemTouchHelper ith = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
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
        ith.attachToRecyclerView(binding.menuRecycler);

        binding.btnAddMenuAction.setOnClickListener(v ->
                ActionPicker.show(this, "", binding2 -> {
                    if (ActionRegistry.A_NONE.equals(binding2)) {
                        Toast.makeText(this, R.string.act_none, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    items.add(binding2);
                    adapter.notifyItemInserted(items.size() - 1);
                    persist();
                }, true));

        binding.btnResetMenu.setOnClickListener(v -> {
            Prefs.resetMenuActions(this);
            loadItems();
            adapter.notifyDataSetChanged();
            Toast.makeText(this, R.string.gesture_reset_done, Toast.LENGTH_SHORT).show();
        });
    }

    private void loadItems() {
        items.clear();
        for (String s : Prefs.getMenuActions(this).split(",")) {
            s = s.trim();
            if (!s.isEmpty()) items.add(s);
        }
    }

    private void persist() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(items.get(i));
        }
        Prefs.setMenuActions(this, sb.toString());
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
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_menu_action, parent, false);
            return new VH(v);
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            final int p = pos;
            String binding = items.get(pos);
            String id = ActionRegistry.actionIdOf(binding);
            ActionRegistry.Action action = ActionRegistry.find(id);
            h.icon.setImageDrawable(ActionRegistry.iconDrawable(MenuCustomActivity.this, binding));
            h.icon.setColorFilter(ActionRegistry.usesAppIcon(id) ? null
                    : androidx.core.content.ContextCompat.getColor(
                            MenuCustomActivity.this, R.color.text_primary));
            h.label.setText(ActionRegistry.name(MenuCustomActivity.this, binding));
            // 长按行由 ItemTouchHelper 处理拖拽排序；短按换动作，右侧按钮删除
            // 位置不能用 onBind 时捕获的 pos：删/排之后它可能已过期，会 IndexOutOfBounds，得实时取。
            h.itemView.setOnClickListener(v -> {
                int cp = h.getBindingAdapterPosition();
                if (cp == androidx.recyclerview.widget.RecyclerView.NO_POSITION || cp >= items.size()) return;
                ActionPicker.show(MenuCustomActivity.this, items.get(cp), binding2 -> {
                    int cp2 = h.getBindingAdapterPosition();
                    if (cp2 == androidx.recyclerview.widget.RecyclerView.NO_POSITION || cp2 >= items.size()) return;
                    items.set(cp2, binding2);
                    adapter.notifyItemChanged(cp2);
                    persist();
                }, true);
            });
            h.delete.setOnClickListener(v -> {
                int cp = h.getBindingAdapterPosition();
                if (cp == androidx.recyclerview.widget.RecyclerView.NO_POSITION || cp >= items.size()) return;
                items.remove(cp);
                adapter.notifyItemRemoved(cp);
                persist();
            });
        }

        @Override public int getItemCount() { return items.size(); }
    }
}
