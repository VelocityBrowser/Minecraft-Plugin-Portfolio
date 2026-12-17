package org.convergence.cosmetics;

/** Calibration for the original Lanshan Christmas 1 and Icecream model geometry.
 * All model coordinates are in the original JSON's 16-unit item coordinate system.
 * x/right, y/up and z/forward are player-local block coordinates relative to eyes.
 * Only NONE transforms opt in: the original HEAD transform is deliberately bypassed.
 */
final class ModelFit {
    record Fit(double px,double py,double pz,double x,double y,double z) {}
    record Point(double x,double y,double z) {}
    static Fit forId(String id){return switch(id){
        // Anchor main brim/root of each model, not the lowest decoration/ear flap.
        case "winter_knitted_hat" -> new Fit(8,0,8,0,.12,0);
        case "festive_reindeer_antlers" -> new Fit(8,1,8,0,.13,0);
        case "nutcracker_hat" -> new Fit(8,0,8,0,.21,0);
        case "icecream_hat" -> new Fit(8,0,8,0,.15,0);
        // Neck collar, shoulder top, shoulder straps, and backpack strap respectively.
        case "winter_scarf" -> new Fit(8,0,8,0,-.20,0);
        case "festive_robe" -> new Fit(8,16,14,0,-.22,-.18);
        case "nutcracker_drum" -> new Fit(8,11,15,0,-.26,-.12);
        case "soda_backpack" -> new Fit(6,11,10,0,-.24,-.08);
        default -> null;
    };}
    static Point center(Fit f,double size){
        // ItemDisplay flips the raw model 180° around Y; model +X is right,
        // model +Z is backwards in the player's local coordinates.
        return new Point(f.x+(8-f.px)*size/16.0,f.y+(8-f.py)*size/16.0,f.z+(f.pz-8)*size/16.0);
    }
    static Point local(double x,double y,double z,boolean head,double pitch){
        if(!head)return new Point(x,y,z);
        // Rotate around a neck pivot 0.12 below eye height, not around the item's centre.
        double p=Math.toRadians(pitch),dy=y+.12;
        return new Point(x,dy*Math.cos(p)-z*Math.sin(p)-.12,dy*Math.sin(p)+z*Math.cos(p));
    }
}
