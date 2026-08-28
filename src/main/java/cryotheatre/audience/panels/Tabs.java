package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Rect;
import cryotheatre.vulkan.GpuTexture;
import cryotheatre.vulkan.Texture;

import java.awt.*;
import java.util.HashMap;
import java.util.Map;

public class Tabs {

    private final Map<String, GpuTexture> iconCache = new HashMap<>();

    Stage stage;
    InputHandler input;
    public Tabs(Stage stage) {
        this.stage = stage;
        this.input = stage.input;

        initTabAnimState();
    }

    private record TabDef(String iconPath, String label) {}

    private final TabDef[] TABS = {
            new TabDef("scene", "Scene Builder"),
            new TabDef("particle", "Particles"),
            new TabDef("pencil", "LB Scripting"),
            new TabDef("rigging", "Rigging")
    };

    private int selectedTabIndex = 0;

    private boolean tabsExpanded = false;
    private boolean tabsHovered = false;

    private float tabHeightPop = 0f;
    private float tabHeightPopVel = 0f;

    private float tabOpacity = 0.3f;
    private float tabOpacityVel = 0f;

    private float[] tabSlideX;
    private float[] tabSlideXVel;
    private float[] tabIconOpacity;
    private float[] tabIconOpacityVel;

    private boolean tabsClickWasDown = false;

    private static final float TAB_ICON_SIZE = 48f;
    private static final float TAB_SLOT_SIZE = 64f;
    private static final float TAB_HEIGHT_POP_AMOUNT = 10f;

    private float tabWidth = TAB_SLOT_SIZE;
    private float tabWidthVel = 0f;

    public void initTabAnimState() {
        int n = TABS.length;
        tabSlideX = new float[n];
        tabSlideXVel = new float[n];
        tabIconOpacity = new float[n];
        tabIconOpacityVel = new float[n];
        for (int i = 0; i < n; i++) {
            tabIconOpacity[i] = (i == selectedTabIndex) ? 1f : 0f;
            tabSlideX[i] = targetSlideXFor(i, selectedTabIndex);
        }
    }

    public void drawTabs() {
        Rect base = Stage.Panel.TABS.rect;

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !tabsClickWasDown;
        tabsClickWasDown = mouseDown;

        float collapsedWidth = TAB_SLOT_SIZE;
        float expandedWidth = TAB_SLOT_SIZE * TABS.length;
        float widthTarget = tabsExpanded ? expandedWidth : collapsedWidth;
        float[] widthResult = stage.springStep(tabWidth, tabWidthVel, widthTarget, 340f, 20f);
        tabWidth = widthResult[0];
        tabWidthVel = widthResult[1];
        float currentWidth = tabWidth;

        float currentX = base.x() - (currentWidth - collapsedWidth) / 2f;
        float currentY = base.y() - tabHeightPop / 2f;
        float currentH = base.height() + tabHeightPop;
        Rect currentBounds = new Rect(currentX, currentY, currentWidth, currentH);

        tabsHovered = stage.inside(currentBounds, input.mouseHovered);

        if (clickedNow) {
            if (!tabsExpanded && tabsHovered) {
                tabsExpanded = true;
                snapTabsToCenterOrigin();
            } else if (tabsExpanded) {
                int clickedIndex = tabIndexAt(input.mouseHovered, currentX, currentY);
                if (clickedIndex >= 0) {
                    selectedTabIndex = clickedIndex;
                    tabsExpanded = false;
                } else if (!tabsHovered) {
                    tabsExpanded = false;
                }
            }
        }

        // opacity: fade to full on hover OR while expanded, else resting 30%
        float opacityTarget = (tabsHovered || tabsExpanded) ? 1f : 0.3f;
        float[] opacityResult = stage.springStep(tabOpacity, tabOpacityVel, opacityTarget, 220f, 20f);
        tabOpacity = opacityResult[0];
        tabOpacityVel = opacityResult[1];

        // height pop: only while expanded
        float heightTarget = tabsExpanded ? TAB_HEIGHT_POP_AMOUNT : 0f;
        float[] heightResult = stage.springStep(tabHeightPop, tabHeightPopVel, heightTarget, 140f, 10f);
        tabHeightPop = heightResult[0];
        tabHeightPopVel = heightResult[1];

        // background panel
        stage.fillRoundRect(currentX, currentY, currentWidth, currentH, 9.0f, stage.t, stage.BG, tabOpacity * 0.3f);
        stage.drawRoundRect(currentX, currentY, currentWidth, currentH, 9.0f, 2.0f, stage.t, stage.BORDER, tabOpacity);

        // per-tab icon slide + fade
        for (int i = 0; i < TABS.length; i++) {
            float slideTarget = targetSlideXFor(i, selectedTabIndex);
            float[] slideResult = stage.springStep(tabSlideX[i], tabSlideXVel[i], slideTarget, 220f, 18f);
            tabSlideX[i] = slideResult[0];
            tabSlideXVel[i] = slideResult[1];

            float iconOpacityTarget;
            if (!tabsExpanded) {
                iconOpacityTarget = (i == selectedTabIndex) ? 1f : 0f;
            } else {
                float separation = Math.abs(tabSlideX[i] - tabSlideX[selectedTabIndex]) / TAB_SLOT_SIZE;
                float fadeIn = Math.min(1f, separation);
                iconOpacityTarget = (i == selectedTabIndex) ? 1f : 0.4f * fadeIn;
            }
            float[] iconOpResult = stage.springStep(tabIconOpacity[i], tabIconOpacityVel[i], iconOpacityTarget, 220f, 24f);
            tabIconOpacity[i] = iconOpResult[0];
            tabIconOpacityVel[i] = iconOpResult[1];

            float slotPadding = (TAB_SLOT_SIZE - TAB_ICON_SIZE) / 2f;
            float iconX;
            if (tabsExpanded) {
                iconX = currentX + tabSlideX[i] + slotPadding;
            } else {
                iconX = currentX + (tabSlideX[i] - selectedTabIndex * TAB_SLOT_SIZE) + slotPadding;
            }
            float iconY = currentY + (currentH - TAB_ICON_SIZE) / 2f;
            float iconOpacity = tabIconOpacity[i];
            if (i == selectedTabIndex) {
                iconOpacity *= tabOpacity;
            }
            float combinedAlpha = Math.max(0f, Math.min(1f, iconOpacity));
            if (combinedAlpha > 0.2f) {
                stage.drawImage(iconFor(TABS[i]), iconX, iconY, TAB_ICON_SIZE, TAB_ICON_SIZE, combinedAlpha);
            }
        }
    }

    /** Slide target for tab index i, given which tab is currently selected — selected
     *  tab lands centered (slot 1 of however many slots are visible), others fan out
     *  left-to-right in their natural TABS order around it. */
    private float targetSlideXFor(int i, int selected) {
        return i * TAB_SLOT_SIZE;
    }

    private int tabIndexAt(double[] mouse, float panelX, float panelY) {
        if (mouse == null) return -1;
        for (int i = 0; i < TABS.length; i++) {
            float slotX = panelX + tabSlideX[i];
            float slotY = panelY + (Stage.Panel.TABS.rect.height() + tabHeightPop - TAB_SLOT_SIZE) / 2f;
            Rect slotRect = new Rect(slotX, slotY, TAB_SLOT_SIZE, TAB_SLOT_SIZE);
            if (stage.inside(slotRect, mouse)) return i;
        }
        return -1;
    }

    private void snapTabsToCenterOrigin() {
        float startX = selectedTabIndex * TAB_SLOT_SIZE;
        for (int i = 0; i < TABS.length; i++) {
            tabSlideX[i] = startX;
            tabSlideXVel[i] = 0f;
        }
    }

    private GpuTexture iconFor(TabDef tab) {
        return iconCache.computeIfAbsent(tab.iconPath(), path ->
                new Texture(stage.engine.vulkan, "/textures/ui/icons/" + path + ".png"));
    }

    public int getSelectedTabIndex() {
        return selectedTabIndex;
    }

    public void setSelectedTabIndex(int index) {
        if (index < 0 || index >= TABS.length || index == selectedTabIndex) return;
        selectedTabIndex = index;
        tabsExpanded = false;
        initTabAnimState();
    }
}
