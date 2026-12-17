package org.convergence.cosmetics;

import java.util.*;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerMoveEvent;

/** Mounted head and chest cosmetics, separate from real equipment. */
public final class HeadEquipment implements Listener {
    private static HeadEquipment active;
    private final ConvergenceCosmetics plugin;
    private static final ConvergenceCosmetics.Slot[] MOUNTED={ConvergenceCosmetics.Slot.HEAD,ConvergenceCosmetics.Slot.CHEST};
    private final Map<ConvergenceCosmetics.Session,EnumMap<ConvergenceCosmetics.Slot,ItemDisplay>> previews=new IdentityHashMap<>();
    private record Pose(float yaw,float pitch,float x,float y,float z,float scale) {}
    private record Attachment(UUID owner,ConvergenceCosmetics.Slot slot) {}
    private final Map<ItemDisplay,Pose> poses=new IdentityHashMap<>();
    private final Map<Attachment,Integer> retry=new HashMap<>();
    private final Map<UUID,TurnPrediction> turns=new HashMap<>();
    private boolean warned;
    // Opt-in for third-person self inspection; default hidden to keep first-person clear.
    private final Set<UUID> selfView=new HashSet<>();
    private HeadEquipment(ConvergenceCosmetics p){plugin=p;}
    static void start(ConvergenceCosmetics p){active=new HeadEquipment(p);Bukkit.getPluginManager().registerEvents(active,p);}
    static boolean ownVisibility(boolean visible,Player owner,Player viewer){
        return visible&&(!owner.getUniqueId().equals(viewer.getUniqueId())||(active!=null&&active.selfView.contains(owner.getUniqueId())));
    }
    static boolean selfCommand(CommandSender sender,String[] args){
        if(args.length==0||!args[0].equalsIgnoreCase("self"))return false;
        if(!(sender instanceof Player p)){sender.sendMessage("Players only.");return true;}
        if(!p.hasPermission("convergence.cosmetics.use")){sender.sendMessage("§cNo permission.");return true;}
        if(active==null)return true;
        UUID id=p.getUniqueId();boolean shown=active.selfView.contains(id);
        if(args.length==1)shown=!shown;
        else if(args.length==2&&args[1].equalsIgnoreCase("on"))shown=true;
        else if(args.length==2&&args[1].equalsIgnoreCase("off"))shown=false;
        else if(args.length==2&&args[1].equalsIgnoreCase("status")){
            sender.sendMessage("§7Self cosmetics: "+(shown?"§aON":"§cOFF"));return true;
        }else{sender.sendMessage("§eUsage: /ccosmetics self [on|off|status]");return true;}
        if(shown)active.selfView.add(id);else active.selfView.remove(id);
        sender.sendMessage(shown?"§aSelf cosmetics shown. Use /ccosmetics self off for first-person play.":"§aSelf cosmetics hidden. Others can still see your outfit.");
        return true;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void look(PlayerMoveEvent event){
        Player p=event.getPlayer();Location to=event.getTo();
        if(to==null||plugin.sessions.containsKey(p.getUniqueId()))return;
        var w=plugin.worn.get(p.getUniqueId());if(w==null)return;
        var c=w.current.head();var d=w.displays.get(ConvergenceCosmetics.Slot.HEAD);
        if(c==null||d==null||!d.isValid()||!p.equals(d.getVehicle()))return;
        try{turns.computeIfAbsent(p.getUniqueId(),k->new TurnPrediction()).sample(to.getYaw(),to.getPitch(),System.nanoTime());position(p,d,c,p.getEyeHeight(true)/1.62,to);}catch(RuntimeException|LinkageError ex){warn(ex);}
    }
    static void stop(){if(active!=null){for(var group:active.previews.values())for(ItemDisplay d:group.values())d.remove();active.previews.clear();active.poses.clear();active.retry.clear();active.turns.clear();active.selfView.clear();active=null;}}
    static ConvergenceCosmetics.Cosmetic displayCosmetic(ConvergenceCosmetics.Cosmetic c){return c!=null&&(c.slot()==ConvergenceCosmetics.Slot.HEAD||c.slot()==ConvergenceCosmetics.Slot.CHEST)?null:c;}
    static void preview(ConvergenceCosmetics.Session s){if(active!=null)try{active.refreshPreview(s);}catch(RuntimeException|LinkageError e){active.warn(e);}}
    static void tick(ConvergenceCosmetics p){if(active!=null)active.sync();}
    static double menuZoom(double configured){return Math.min(1.45,configured*1.10);}
    static String tileLabel(String name,String state){
        String remaining=name.strip().replaceAll("\\s+"," ");
        if(remaining.length()<=16)return remaining+"\n"+state;
        int cut=remaining.lastIndexOf(' ',16);if(cut<1)cut=16;
        String first=remaining.substring(0,cut).strip();remaining=remaining.substring(cut).strip();
        if(remaining.length()>16)remaining=remaining.substring(0,15).stripTrailing()+"…";
        return first+"\n"+remaining+"\n"+state;
    }
    private void warn(Throwable t){if(!warned){warned=true;plugin.getLogger().log(Level.WARNING,"Mounted cosmetic unavailable; real equipment is unchanged",t);}}
    private static ConvergenceCosmetics.Cosmetic item(ConvergenceCosmetics.Outfit o,ConvergenceCosmetics.Slot slot){return slot==ConvergenceCosmetics.Slot.HEAD?o.head():o.chest();}
    private void discard(ItemDisplay d){if(d!=null){poses.remove(d);d.remove();}}
    private void refreshPreview(ConvergenceCosmetics.Session s){
        var old=previews.remove(s);if(old!=null)for(ItemDisplay d:old.values()){discard(d);s.all.remove(d);}
        // Copy only to mannequin; never modify real player inventory.
        EntityEquipment source=s.p.getEquipment(),target=s.model.getEquipment();
        if(source!=null&&target!=null)for(EquipmentSlot slot:ConvergenceCosmetics.GEAR){ItemStack stack=source.getItem(slot);target.setItem(slot,stack==null?null:stack.clone(),true);}
        var group=new EnumMap<ConvergenceCosmetics.Slot,ItemDisplay>(ConvergenceCosmetics.Slot.class);
        previews.put(s,group);
        for(var slot:MOUNTED){var c=item(s.pending,slot);if(c==null)continue;
            ItemDisplay d=create(s.model,c,s.modelScale,List.of(s.p));if(d!=null){s.all.add(d);group.put(slot,d);}}
    }
    private ItemDisplay create(LivingEntity owner,ConvergenceCosmetics.Cosmetic c,double scale,Collection<Player> viewers){
        // Allow both of our own mounted models, but never displace an unrelated passenger.
        for(Entity passenger:owner.getPassengers())if(!(passenger instanceof ItemDisplay d)||!poses.containsKey(d))return null;
        Location origin=owner.getLocation().clone();origin.setYaw(0);origin.setPitch(0);
        ItemDisplay d=owner.getWorld().spawn(origin,ItemDisplay.class,e->{
            e.setPersistent(false);e.setGravity(false);e.setInvulnerable(true);e.setVisibleByDefault(false);
            e.setBillboard(Display.Billboard.FIXED);e.setViewRange(1.5f);e.setTeleportDuration(0);
            e.setItemDisplayTransform(c.transform());e.setItemStack(c.stack().clone());e.setInterpolationDuration(0);
        });
        try{position(owner,d,c,scale);for(Player v:viewers)v.showEntity(plugin,d);
            if(!owner.addPassenger(d)){discard(d);return null;}return d;
        }catch(RuntimeException|LinkageError ex){discard(d);throw ex;}
    }
    private static float angleDelta(float a,float b){return Math.abs((float)Math.IEEEremainder(a-b,360));}
    private void position(LivingEntity owner,ItemDisplay d,ConvergenceCosmetics.Cosmetic c,double scale){
        position(owner,d,c,scale,owner.getLocation());
    }
    private void position(LivingEntity owner,ItemDisplay d,ConvergenceCosmetics.Cosmetic c,double scale,Location loc){
        boolean head=c.slot()==ConvergenceCosmetics.Slot.HEAD;
        float baseYaw=!head&&owner instanceof Player p?p.getBodyYaw():loc.getYaw();
        float pitch=head?loc.getPitch():0;
        if(head&&owner instanceof Player p){
            TurnPrediction turn=turns.get(p.getUniqueId());
            if(turn!=null){long now=System.nanoTime();baseYaw=turn.yaw(baseYaw,now);pitch=turn.pitch(pitch,now);}
        }
        float yaw=baseYaw+c.yaw();
        double r=Math.toRadians(head?yaw:baseYaw);
        var fit=c.transform()==ItemDisplay.ItemDisplayTransform.NONE?ModelFit.forId(c.nexoId()):null;
        float size=(float)((head&&fit==null?.625:1.0)*c.scale()*scale);
        double delta=owner.getEyeHeight()-owner.getHeight();
        double lx=c.x(),ly=c.y(),lz=c.z();
        if(fit!=null){
            var center=ModelFit.center(fit,c.scale());
            var local=ModelFit.local(center.x()+lx,center.y()+ly,center.z()+lz,head,pitch);
            lx=local.x();ly=local.y();lz=local.z();
        }
        float x=(float)((-Math.cos(r)*lx-Math.sin(r)*lz)*scale);
        float y=(float)(delta+ly*scale);
        float z=(float)((-Math.sin(r)*lx+Math.cos(r)*lz)*scale);
        Pose prev=poses.get(d);
        if(prev!=null&&angleDelta(prev.yaw,yaw)<.1f&&angleDelta(prev.pitch,pitch)<.1f&&Math.abs(prev.x-x)<.001f&&Math.abs(prev.y-y)<.001f&&Math.abs(prev.z-z)<.001f&&Math.abs(prev.scale-size)<.001f)return;
        double hy=Math.toRadians(-yaw)*.5,hp=Math.toRadians(pitch)*.5;
        float sy=(float)Math.sin(hy),cy=(float)Math.cos(hy),sx=(float)Math.sin(hp),cx=(float)Math.cos(hp);
        var t=d.getTransformation();t.getTranslation().set(x,y,z);t.getScale().set(size,size,size);
        t.getLeftRotation().set(cy*sx,sy*cx,-sy*sx,cy*cx);
        d.setInterpolationDuration(owner instanceof Player?0:(prev==null?0:1));d.setInterpolationDelay(0);d.setTransformation(t);
        poses.put(d,new Pose(yaw,pitch,x,y,z,size));
    }
    private void sync(){
        poses.keySet().removeIf(d->!d.isValid());
        for(var it=previews.entrySet().iterator();it.hasNext();){var e=it.next();var s=e.getKey();var group=e.getValue();
            if(plugin.sessions.get(s.p.getUniqueId())!=s){for(var d:group.values())discard(d);it.remove();continue;}
            for(var slot:MOUNTED){var d=group.get(slot);var c=item(s.pending,slot);if(d==null)continue;
                if(!d.isValid()||c==null){discard(d);group.remove(slot);continue;}
                try{position(s.model,d,c,s.modelScale);}catch(RuntimeException|LinkageError ex){warn(ex);discard(d);group.remove(slot);}}
        }
        Map<UUID,Player> online=new HashMap<>();for(Player p:Bukkit.getOnlinePlayers())online.put(p.getUniqueId(),p);
        retry.keySet().removeIf(k->!online.containsKey(k.owner()));
        turns.keySet().removeIf(k->!online.containsKey(k)||!plugin.worn.containsKey(k)||plugin.sessions.containsKey(k));
        selfView.retainAll(online.keySet());
        for(var entry:plugin.worn.entrySet()){
            UUID id=entry.getKey();Player p=online.get(id);var w=entry.getValue();
            for(var slot:MOUNTED){var c=item(w.current,slot);var key=new Attachment(id,slot);ItemDisplay d=w.displays.get(slot);
                if(p==null||c==null||plugin.sessions.containsKey(id)){if(d!=null){discard(d);w.displays.remove(slot);}retry.remove(key);continue;}
                try{
                    if(d!=null&&(!d.isValid()||!p.equals(d.getVehicle()))){discard(d);w.displays.remove(slot);d=null;}
                    double scale=p.getEyeHeight(true)/1.62;
                    if(d==null){if(plugin.ticks<retry.getOrDefault(key,0))continue;retry.put(key,plugin.ticks+20);
                        List<Player> viewers=new ArrayList<>();for(UUID v:w.viewers){Player viewer=online.get(v);if(viewer!=null)viewers.add(viewer);}
                        d=create(p,c,scale,viewers);if(d!=null){w.displays.put(slot,d);retry.remove(key);}
                    }else position(p,d,c,scale);
                }catch(RuntimeException|LinkageError ex){warn(ex);discard(d);w.displays.remove(slot);retry.put(key,plugin.ticks+100);}
            }
        }
    }
}
