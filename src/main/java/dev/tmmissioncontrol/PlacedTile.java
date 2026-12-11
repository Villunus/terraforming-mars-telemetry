package dev.tmmissioncontrol;

public final class PlacedTile {
    public int hex;
    public String type = "";
    public int ownerId;
    /** The card or project that placed a city, for naming the VP it earns. */
    public String source = "";

    public boolean city() {
        return "city".equals(type) || "capital".equals(type);
    }

    public boolean greenery() {
        return "greenery".equals(type);
    }

    public boolean ocean() {
        return "ocean".equals(type);
    }

    public boolean capital() {
        return "capital".equals(type);
    }

    public boolean commercialDistrict() {
        return "commercialdistrict".equals(type);
    }
}
