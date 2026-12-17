package org.convergence.cosmetics;
public class ModelFitTest {
  static void eq(double a,double b){if(Math.abs(a-b)>1e-8)throw new AssertionError(a+" != "+b);}
  public static void main(String[] args){
    String[] ids={"winter_knitted_hat","festive_reindeer_antlers","nutcracker_hat","icecream_hat","winter_scarf","festive_robe","nutcracker_drum","soda_backpack"};
    for(String id:ids)for(double scale:new double[]{.5,.9,1.2}){
      var f=ModelFit.forId(id);if(f==null)throw new AssertionError(id);
      var p=ModelFit.center(f,scale);
      eq(p.x()+(f.px()-8)*scale/16,f.x());
      eq(p.y()+(f.py()-8)*scale/16,f.y());
      eq(p.z()-(f.pz()-8)*scale/16,f.z());
      var q=ModelFit.local(p.x(),p.y(),p.z(),true,45);
      eq(Math.hypot(q.y()+.12,q.z()),Math.hypot(p.y()+.12,p.z()));
      var neutral=ModelFit.local(p.x(),p.y(),p.z(),true,0);eq(neutral.y(),p.y());eq(neutral.z(),p.z());
    }
    if(ModelFit.forId("unknown")!=null)throw new AssertionError("Unknown model should retain legacy rendering");
    System.out.println("PASS: 8 model anchors at 3 scales; rotation preserves neck-pivot distance; unknown model fallback");
  }
}
