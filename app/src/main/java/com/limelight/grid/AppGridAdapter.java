package com.limelight.grid;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.limelight.AppView;
import com.limelight.LimeLog;
import com.limelight.launcher.Library;
import com.limelight.nvstream.http.NvApp;
import com.limelight.preferences.StreamProfile;
import com.limelight.preferences.XrProfile;
import com.limelight.ui.MoonColors;
import com.limelight.R;
import com.limelight.grid.assets.CachedAppAssetLoader;
import com.limelight.grid.assets.DiskAssetLoader;
import com.limelight.grid.assets.MemoryAssetLoader;
import com.limelight.grid.assets.NetworkAssetLoader;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.preferences.PreferenceConfiguration;

import java.util.List;
import java.util.Set;

@SuppressWarnings("unchecked")
public class AppGridAdapter extends GenericGridAdapter<AppView.AppObject> {
    private static final int ART_WIDTH_PX = 300;
    private static final int SMALL_WIDTH_DP = 100;
    private static final int LARGE_WIDTH_DP = 150;

    private final ComputerDetails computer;
    private final String uniqueId;
    public interface Actions {
        void toggleFavourite(int id);
        void editProfile(NvApp app);
    }

    private final Actions actions;
    private Library library;

    private CachedAppAssetLoader loader;
    public AppGridAdapter(Context context, PreferenceConfiguration prefs, ComputerDetails computer, String uniqueId, Actions actions) {
        super(context, getLayoutIdForPreferences(prefs));

        this.computer = computer;
        this.uniqueId = uniqueId;
        this.actions = actions;

        updateLayoutWithPreferences(context, prefs);
    }

    // Filtering and ordering use the per-PC library. Keep the complete
    // server catalogue in AppView so a filter can never look like removal.
    public void show(List<NvApp> games, Library library, Set<Integer> hidden, int running) {
        this.library = library;
        itemList.clear();
        for (NvApp game : games) {
            AppView.AppObject item = new AppView.AppObject(game);
            item.isHidden = hidden.contains(game.getAppId());
            item.isRunning = game.getAppId() == running;
            itemList.add(item);
        }
        notifyDataSetChanged();
    }

    public void cache(NvApp app) {
        loader.queueCacheLoad(app);
    }

    private static int getLayoutIdForPreferences(PreferenceConfiguration prefs) {
        if (prefs.smallIconMode) {
            return R.layout.app_grid_item_small;
        }
        else {
            return R.layout.app_grid_item;
        }
    }

    public void updateLayoutWithPreferences(Context context, PreferenceConfiguration prefs) {
        int dpi = context.getResources().getDisplayMetrics().densityDpi;
        int dp;

        if (prefs.smallIconMode) {
            dp = SMALL_WIDTH_DP;
        }
        else {
            dp = LARGE_WIDTH_DP;
        }

        double scalingDivisor = ART_WIDTH_PX / (dp * (dpi / 160.0));
        if (scalingDivisor < 1.0) {
            // We don't want to make them bigger before draw-time
            scalingDivisor = 1.0;
        }
        LimeLog.info("Art scaling divisor: " + scalingDivisor);

        if (loader != null) {
            // Cancel operations on the old loader
            cancelQueuedOperations();
        }

        this.loader = new CachedAppAssetLoader(computer, scalingDivisor,
                new NetworkAssetLoader(context, uniqueId),
                new MemoryAssetLoader(),
                new DiskAssetLoader(context),
                BitmapFactory.decodeResource(context.getResources(), R.drawable.no_app_image));

        // This will trigger the view to reload with the new layout
        setLayoutId(getLayoutIdForPreferences(prefs));
    }

    public void cancelQueuedOperations() {
        loader.cancelForegroundLoads();
        loader.cancelBackgroundLoads();
        loader.freeCacheMemory();
    }

    @Override
    public void populateView(View parentView, ImageView imgView, ProgressBar prgView, TextView txtView, ImageView overlayView, AppView.AppObject obj) {
        // Let the cached asset loader handle it
        loader.populateImageView(obj.app, imgView, txtView);

        int id = obj.app.getAppId();
        TextView star = parentView.findViewById(R.id.gameStar);
        boolean favourite = library.starred(id);
        star.setSelected(favourite);
        star.setText(favourite ? "★" : "☆");
        star.setTextColor(favourite ? MoonColors.GOLD : MoonColors.WHITE);
        star.setContentDescription(context.getString(R.string.xrl_favs) + " · " + obj);
        star.setOnClickListener(v -> actions.toggleFavourite(id));
        View profile = parentView.findViewById(R.id.gameProfile);
        profile.setVisibility(XrProfile.name(computer.uuid, id) == null ? View.GONE : View.VISIBLE);
        profile.setBackgroundResource(StreamProfile.saved(context, computer.uuid, id)
                ? R.drawable.moon_primary : R.drawable.moon_button);
        profile.setContentDescription(context.getString(R.string.profile_title) + " · " + obj);
        profile.setOnClickListener(v -> actions.editProfile(obj.app));

        if (obj.isRunning) {
            // Show the play button overlay
            overlayView.setImageResource(R.drawable.ic_play);
            overlayView.setVisibility(View.VISIBLE);
        }
        else {
            overlayView.setVisibility(View.GONE);
        }

        if (obj.isHidden) {
            parentView.setAlpha(0.40f);
        }
        else {
            parentView.setAlpha(1.0f);
        }
    }
}
