package com.bkggds.denclipvault;

/** Folder with its chip colour. */
class Folder {
    long id;
    String name = "";
    int color;
    boolean isDefault;

    @Override
    public String toString() {
        return name;
    }
}
