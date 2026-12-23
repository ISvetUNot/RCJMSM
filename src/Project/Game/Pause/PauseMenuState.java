package Project.Game.Pause;

import Project.Game.Fov;

import java.util.List;

public final class PauseMenuState {
    //region Types
    public enum Page { MAIN, SETTINGS, CONTROLS, UDP_SETTINGS }
    public enum Item { RESUME, RESTART, SETTINGS, UDP_SETTINGS, CONTROLS, TOGGLE_HUD, MAIN_MENU }
    public enum Row { MUSIC, EFFECTS, FOV, BACK }
    public enum NetworkRow { MAX_PLAYERS, BACK }
    //endregion

    //region Variables
    public static final int VOLUME_MIN = 0, VOLUME_MAX = 100, VOLUME_STEP = 5;
    public static final int DEFAULT_MUSIC_VOLUME = 35, DEFAULT_EFFECTS_VOLUME = 100;
    private List<Item> items = List.of(Item.RESUME, Item.RESTART, Item.SETTINGS, Item.CONTROLS, Item.TOGGLE_HUD, Item.MAIN_MENU);
    private Page page = Page.MAIN;
    private int selected;
    private int homeIndex;
    private int musicVolume = DEFAULT_MUSIC_VOLUME, effectsVolume = DEFAULT_EFFECTS_VOLUME, fov = Fov.DEFAULT;
    private int udpMaxPlayers = 4;
    //endregion

    //region Constructors
    public PauseMenuState() {}
    //endregion

    //region Queries
    public synchronized List<Item> items() { return items; }
    public synchronized Page page() { return page; }
    public synchronized int selected() { return selected; }
    public synchronized int rowCount() {
        return switch (page) {
            case MAIN -> items.size();
            case SETTINGS -> Row.values().length;
            case CONTROLS -> 1;
            case UDP_SETTINGS -> NetworkRow.values().length;
        };
    }
    public synchronized Item selectedItem() { return page == Page.MAIN ? items.get(selected) : null; }
    public synchronized int musicVolume() { return musicVolume; }
    public synchronized int effectsVolume() { return effectsVolume; }
    public synchronized int fov() { return fov; }
    public synchronized int udpMaxPlayers() { return udpMaxPlayers; }
    public synchronized int volumeOf(Row row) {
        return switch (row) {
            case MUSIC -> musicVolume;
            case EFFECTS -> effectsVolume;
            case FOV -> fov;
            case BACK -> -1;
        };
    }
    public static int minOf(Row row) { return row == Row.FOV ? Fov.MIN : VOLUME_MIN; }
    public static int maxOf(Row row) { return row == Row.FOV ? Fov.MAX : VOLUME_MAX; }
    public static int clamp(int value) { return Math.clamp(value, VOLUME_MIN, VOLUME_MAX); }
    //endregion

    //region Changes
    public synchronized void reset() {
        page = Page.MAIN;
        selected = 0;
        homeIndex = 0;
    }
    public synchronized void move(int delta) {
        int count = rowCount();
        selected = Math.floorMod(selected + delta, count);
    }
    public synchronized void select(int index) { if (index >= 0 && index < rowCount()) selected = index; }
    public synchronized Item activate() {
        if (page == Page.MAIN) {
            Item item = items.get(selected);
            if (item == Item.SETTINGS) open(Page.SETTINGS, item);
            else if (item == Item.CONTROLS) open(Page.CONTROLS, item);
            else if (item == Item.UDP_SETTINGS) open(Page.UDP_SETTINGS, item);
            else return item;
            return null;
        }
        if (isBackRow()) back();
        return null;
    }
    public synchronized boolean back() {
        if (page == Page.MAIN) return false;
        page = Page.MAIN;
        selected = homeIndex;
        return true;
    }
    public synchronized boolean adjust(int steps) {
        if (page == Page.UDP_SETTINGS && selected == NetworkRow.MAX_PLAYERS.ordinal()) {
            int next = Math.clamp(udpMaxPlayers + steps, 2, 8);
            boolean changed = next != udpMaxPlayers;
            udpMaxPlayers = next;
            return changed;
        }
        Row row = selectedRow();
        if (row == null) return false;
        return setVolume(row, volumeOf(row) + steps * VOLUME_STEP);
    }
    public synchronized boolean setVolume(Row row, int value) {
        int clamped = Math.clamp(value, minOf(row), maxOf(row));
        if (row == Row.MUSIC) {
            boolean changed = clamped != musicVolume;
            musicVolume = clamped;
            return changed;
        }
        if (row == Row.EFFECTS) {
            boolean changed = clamped != effectsVolume;
            effectsVolume = clamped;
            return changed;
        }
        if (row == Row.FOV) {
            boolean changed = clamped != fov;
            fov = clamped;
            return changed;
        }
        return false;
    }
    public synchronized void setFov(int value) { fov = Math.clamp(value, Fov.MIN, Fov.MAX); }
    public synchronized void setVolumes(int music, int effects) {
        musicVolume = clamp(music);
        effectsVolume = clamp(effects);
    }
    public synchronized void setUdpMaxPlayers(int value) { udpMaxPlayers = Math.clamp(value, 2, 8); }
    public synchronized void setNetworkHost(boolean host) {
        List<Item> updated = host
                ? List.of(Item.RESUME, Item.RESTART, Item.SETTINGS, Item.UDP_SETTINGS, Item.CONTROLS, Item.TOGGLE_HUD, Item.MAIN_MENU)
                : List.of(Item.RESUME, Item.RESTART, Item.SETTINGS, Item.CONTROLS, Item.TOGGLE_HUD, Item.MAIN_MENU);
        if (items.equals(updated)) return;
        Item selectedItem = page == Page.MAIN && selected < items.size() ? items.get(selected) : null;
        items = updated;
        if (page == Page.UDP_SETTINGS && !host) page = Page.MAIN;
        selected = selectedItem == null ? Math.min(selected, rowCount() - 1) : Math.max(0, items.indexOf(selectedItem));
    }
    //endregion

    //region Helpers
    private void open(Page next, Item from) {
        homeIndex = items.indexOf(from);
        page = next;
        selected = 0;
    }
    private Row selectedRow() {
        if (page != Page.SETTINGS || selected >= Row.BACK.ordinal()) return null;
        return Row.values()[selected];
    }
    private boolean isBackRow() { return selected == rowCount() - 1; }
    //endregion
}