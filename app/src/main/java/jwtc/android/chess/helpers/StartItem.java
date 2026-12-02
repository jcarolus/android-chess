package jwtc.android.chess.helpers;

public class StartItem {
    public int iconResourceId;
    public int textResourceId;
    public int descriptionResourceId;
    public Class<?> cls;

    public StartItem(int iconResourceId, int textResourceId, Class<?> cls) {
        this(iconResourceId, textResourceId, 0, cls);
    }

    public StartItem(
            int iconResourceId, int textResourceId, int descriptionResourceId, Class<?> cls) {
        this.iconResourceId = iconResourceId;
        this.textResourceId = textResourceId;
        this.descriptionResourceId = descriptionResourceId;
        this.cls = cls;
    }
}
