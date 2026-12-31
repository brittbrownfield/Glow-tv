package com.glowhome.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Full grid of every installed app. Long-press OK on a tile to add/remove it from the home row. */
public class AllAppsActivity extends Activity {

    private static final int COLS = 5;
    private static final int TILE_DP = 148;

    private Apps apps;
    private LinearLayout grid;
    private TextView header;
    private String lastFocusedPkg;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        apps = new Apps(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                new int[]{0xFF2B1F5C, 0xFF14131C, 0xFF0B0B0F, 0xFF0B0B0F}));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setPadding(dp(58), dp(30), dp(58), dp(40));
        scroll.addView(col);

        header = Ui.text(this, "All apps", 30, 0xFFFFFFFF, false);
        col.addView(header);
        TextView hint = Ui.text(this, "Hold OK on an app to add it to or remove it from your home row", 14, 0xFF9AA0A6, false);
        col.addView(hint);

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gl.leftMargin = -dp(20);
        gl.topMargin = dp(6);
        col.addView(grid, gl);

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void build() {
        grid.removeAllViews();
        List<Apps.App> all = apps.all();
        header.setText("All apps  ·  " + all.size());
        LinearLayout line = null;
        View restore = null;
        for (int i = 0; i < all.size(); i++) {
            Apps.App a = all.get(i);
            if (i % COLS == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setClipChildren(false);
                line.setClipToPadding(false);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) ll.topMargin = -dp(8);
                grid.addView(line, ll);
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setClipChildren(false);
            cell.setClipToPadding(false);

            GlowTile t = Ui.bannerTile(this, a, TILE_DP);
            t.setOnClickListener(v -> {
                try { startActivity(a.launchIntent()); }
                catch (Exception e) { Toast.makeText(this, "Couldn't open that", Toast.LENGTH_SHORT).show(); }
            });
            t.setOnLongClickListener(v -> { menu(all, a); return true; });
            View.OnFocusChangeListener inner = t.getOnFocusChangeListener();
            t.setOnFocusChangeListener((v, has) -> { inner.onFocusChange(v, has); if (has) lastFocusedPkg = a.pkg; });
            cell.addView(t, new LinearLayout.LayoutParams(dp(TILE_DP + 40), ViewGroup.LayoutParams.WRAP_CONTENT));

            boolean onHome = apps.inRow(all, a.pkg);
            TextView label = Ui.text(this, (onHome ? "● " : "") + a.label, 13, 0xFFE8EAED, false);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lab = new LinearLayout.LayoutParams(dp(TILE_DP), ViewGroup.LayoutParams.WRAP_CONTENT);
            lab.topMargin = -dp(14);
            cell.addView(label, lab);

            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(TILE_DP + 40), ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i % COLS != 0) cp.leftMargin = -dp(40) + dp(18);
            line.addView(cell, cp);
            if (a.pkg.equals(lastFocusedPkg)) restore = t;
        }
        if (restore != null) restore.requestFocus();
        else if (grid.getChildCount() > 0) {
            LinearLayout first = (LinearLayout) grid.getChildAt(0);
            ((LinearLayout) first.getChildAt(0)).getChildAt(0).requestFocus();
        }
    }

    private void menu(List<Apps.App> all, Apps.App a) {
        boolean onHome = apps.inRow(all, a.pkg);
        String[] items = {onHome ? "Remove from home row" : "Add to home row", "Open", "App info"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(a.label)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (onHome) apps.removeFromRow(all, a.pkg); else apps.addToRow(all, a.pkg);
                        lastFocusedPkg = a.pkg;
                        build();
                    } else if (which == 1) {
                        startActivity(a.launchIntent());
                    } else {
                        try {
                            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + a.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Exception e) {
                            Toast.makeText(this, "Couldn't open app info", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .show();
    }

    private int dp(float v) { return Ui.dp(this, v); }
}
