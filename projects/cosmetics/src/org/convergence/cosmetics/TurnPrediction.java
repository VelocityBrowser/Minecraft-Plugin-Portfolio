package org.convergence.cosmetics;

/** Small, bounded look-ahead for the server-controlled passenger renderer.
 * All methods run on the main server thread. No movement/position prediction. */
final class TurnPrediction {
    private static final long STALE_NS=85_000_000L;
    private static final double LEAD_MS=35.0, MAX_LEAD=12.0;
    private boolean ready;
    private float yaw,pitch;
    private double yawRate,pitchRate;
    private long at;
    void sample(float y,float p,long now) {
        if(!Float.isFinite(y)||!Float.isFinite(p))return;
        if(ready && now>at && now-at<150_000_000L) {
            double ms=Math.max(15.0,(now-at)/1_000_000.0);
            double dy=delta(y,yaw),dp=p-pitch;
            // No carry-over on stop, teleport-like turn or sharp reversal.
            yawRate= Math.abs(dy)<0.03||Math.abs(dy)>90 ? 0 : dy/ms;
            pitchRate=Math.abs(dp)<0.03||Math.abs(dp)>65 ? 0 : dp/ms;
        } else {yawRate=0;pitchRate=0;}
        yaw=y;pitch=p;at=now;ready=true;
    }
    static double delta(float a,float b){return Math.IEEEremainder((double)a-b,360);}
    static double clamp(double x,double min,double max){return Math.max(min,Math.min(max,x));}
    private double lead(long now) {
        if(!ready||now<at||now-at>=STALE_NS)return 0;
        return LEAD_MS*Math.min(1.0,(STALE_NS-(now-at))/45_000_000.0);
    }
    float yaw(float actual,long now) {
        if(!ready||Math.abs(delta(actual,yaw))>0.5)return actual;
        return (float)Math.IEEEremainder(actual+clamp(yawRate*lead(now),-MAX_LEAD,MAX_LEAD),360);
    }
    float pitch(float actual,long now) {
        if(!ready||Math.abs(actual-pitch)>0.5)return actual;
        return (float)clamp(actual+clamp(pitchRate*lead(now),-MAX_LEAD,MAX_LEAD),-90,90);
    }
}
