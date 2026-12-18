package com.biyi.atlas.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceLocation;

/** Uses the player map and returns to the same author instance. */
final class EditorPreviewScreen extends PlayerAtlasScreen {
    private final EditorAtlasScreen editor;
    private final Screen returnTo;

    EditorPreviewScreen(EditorAtlasScreen editor,Screen returnTo,ResourceLocation dimension) {
        super(dimension,editor.viewport());
        this.editor=editor;
        this.returnTo=returnTo;
    }

    @Override
    public void tick() {
        if(!editor.canResume())AtlasScreen.open();
    }

    @Override
    public void onClose() {
        if(editor.canResume())minecraft.setScreen(returnTo);
        else AtlasScreen.open();
    }
}
