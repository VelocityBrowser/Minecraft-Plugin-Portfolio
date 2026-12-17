package org.convergence.cosmetics;
public class TurnTest {
 public static void main(String[] a){
  TurnPrediction t=new TurnPrediction();long n=1_000_000_000L;
  t.sample(170,0,n);t.sample(-170,10,n+50_000_000L);
  float y=t.yaw(-170,n+50_000_000L),p=t.pitch(10,n+50_000_000L);
  if(y!=-158||p!=17)throw new AssertionError(y+" "+p);
  if(t.yaw(-170,n+140_000_000L)!=-170)throw new AssertionError("stale");
  t.sample(-170,10,n+100_000_000L);
  if(t.yaw(-170,n+100_000_000L)!=-170)throw new AssertionError("stop");
  t.sample(-160,89,n+150_000_000L);
  if(t.pitch(89,n+150_000_000L)!=89)throw new AssertionError("large turn");
  if(t.yaw(50,n+150_000_000L)!=50)throw new AssertionError("mismatch");
  System.out.println("Turn prediction tests passed");
 }
}
