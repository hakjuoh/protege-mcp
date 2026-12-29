package io.github.hakjuoh.protege_mcp.plugins;

/** Runtime availability status of an optional external Protégé plugin bridge. */
public enum BridgeAvailability {
    AVAILABLE("available"),
    NOT_INSTALLED("not_installed"),
    INACTIVE("inactive"),
    INCOMPATIBLE("incompatible"),
    OSGI_UNAVAILABLE("osgi_unavailable");

    private final String wireValue;

    BridgeAvailability(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
