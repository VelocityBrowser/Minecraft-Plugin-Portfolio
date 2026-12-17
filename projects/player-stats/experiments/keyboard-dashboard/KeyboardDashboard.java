package org.convergence.stats;

import java.lang.reflect.*;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.attribute.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/** Java-only overlay. All original 1.1.6 storage, forms and inventory paths are retained. */
public final class KeyboardDashboard implements Listener {
    private static KeyboardDashboard instance;
    private static final int WHITE=0xe6efff, BLUE=0x8ab9ff, MUTED=0x8296b2, GOLD=0xffd077, SILVER=0xd8e8ed, BRONZE=0xe5a575;
    private static final String[] TABS={"Profile","Wealth","Kills","Deaths","Time","Mobs"};
    private static final int[] TAB_ICONS={0xE508,0xE500,0xE501,0xE502,0xE503,0xE504};
    private static final int[] STAT_ICONS={0xE500,0xE501,0xE502,0xE505,0xE503,0xE504,0xE506,0xE507,0xE508};
    private static final String[] STAT_NAMES={"Balance","Player kills","Deaths","K/D ratio","Playtime","Mob kills","XP level","Server online","Wealth rank"};
    private static final int[] STAT_TABS={1,2,3,2,4,5,0,0,1};
    private static final float PANEL_SCALE=0.63f;
    // At one quarter of the previous distance, 0.17 renders ~8% larger.
    private static final float FULLSCREEN_SCALE=0.17f;
    private static final int WIDTH=377, VISIBLE=4;
    private static final Key FONT=Key.key("convergence_stats:keyboard");
    private final JavaPlugin plugin;
    private final Map<UUID,Session> sessions=new HashMap<>();
    private final Class<?> category,snapshot,economy;
    private final Object[] categories;
    private final Method bedrock,provider,getSnapshot,display,rank,money,ratio,count,duration,scanStatus;
    private final Field rankings,ready;
    private final Method snapId,snapName,snapBalance,snapKills,snapDeaths,snapMobs,snapTicks;
    private static final class Session {
        final Player player; TextDisplay panel; int tab,selected,first,mask,previous,held,age,idle; boolean armed;
        Component last;
        Location anchor, origin; TextDisplay backdrop; boolean portraits=true, correcting, fullscreen; float scale=PANEL_SCALE;
        final Map<AttributeInstance,AttributeModifier> locks=new LinkedHashMap<>();
        final ItemDisplay[] heads=new ItemDisplay[VISIBLE];
        final UUID[] headIds=new UUID[VISIBLE];
        final Map<UUID,ItemStack> skinCache=new HashMap<>();
        Session(Player p,int tab){player=p;this.tab=tab;}
    }
    private KeyboardDashboard(JavaPlugin p) throws ReflectiveOperationException {
        plugin=p; Class<?> root=p.getClass(); ClassLoader cl=root.getClassLoader();
        category=Class.forName(root.getName()+"$Category",false,cl); snapshot=Class.forName(root.getName()+"$Snapshot",false,cl);
        economy=Class.forName("net.milkbowl.vault.economy.Economy",false,cl); categories=category.getEnumConstants();
        if(categories.length!=5 || !Arrays.toString(categories).equals("[MONEY, KILLS, DEATHS, TIME, MOBS]")) throw new IllegalStateException("Unexpected leaderboard categories");
        bedrock=method(root,"isBedrock",Player.class); provider=method(root,"provider"); getSnapshot=method(root,"snapshot",OfflinePlayer.class,economy);
        display=method(root,"display",category,snapshot); rank=method(root,"rank",category,UUID.class); money=method(root,"money",double.class);
        ratio=method(root,"ratio",snapshot); count=method(root,"count",int.class); duration=method(root,"duration",long.class); scanStatus=method(root,"scanStatus");
        rankings=field(root,"rankings"); ready=field(root,"ready");
        snapId=method(snapshot,"id"); snapName=method(snapshot,"name"); snapBalance=method(snapshot,"balance"); snapKills=method(snapshot,"kills"); snapDeaths=method(snapshot,"deaths"); snapMobs=method(snapshot,"mobs"); snapTicks=method(snapshot,"ticks");
    }
    private static Method method(Class<?> t,String n,Class<?>... args)throws ReflectiveOperationException{Method m=t.getDeclaredMethod(n,args);m.setAccessible(true);return m;}
    private static Field field(Class<?> t,String n)throws ReflectiveOperationException{Field f=t.getDeclaredField(n);f.setAccessible(true);return f;}
    public static void install(JavaPlugin p){
        try {KeyboardDashboard d=new KeyboardDashboard(p); Bukkit.getPluginManager().registerEvents(d,p); Bukkit.getScheduler().runTaskTimer(p,d::tick,1L,1L);instance=d;}
        catch(Exception|LinkageError e){p.getLogger().log(Level.WARNING,"Keyboard dashboard unavailable; classic stats remain enabled",e);}
    }
    public static void shutdown(JavaPlugin p){if(instance!=null&&instance.plugin==p){for(Session s:new ArrayList<>(instance.sessions.values()))instance.close(s.player);instance=null;}}
    public static boolean handle(JavaPlugin plugin,CommandSender sender,Command command,String[] args){
        KeyboardDashboard d=instance;if(d==null||d.plugin!=plugin||!(sender instanceof Player p))return false;
        try {
            if(!p.hasPermission("convergence.stats.use"))return false;
            if(Boolean.TRUE.equals(d.bedrock.invoke(plugin,p)))return false;
            if(args.length>0&&args[0].equalsIgnoreCase("classic")){d.close(p);return false;}
            if(d.sessions.containsKey(p.getUniqueId())){d.close(p);return true;}
            if(args.length>0&&args[0].equalsIgnoreCase("close"))return true;
            if(!plugin.getConfig().getBoolean("appearance.java-keyboard-dashboard",true))return false;
            if(!p.isOnGround()||p.isInsideVehicle()||p.isFlying()||p.isSleeping()||p.isDead()||p.getGameMode()==GameMode.SPECTATOR||p.isSwimming()||p.isGliding()){
                p.sendMessage("§9Convergence §7» Stand on solid ground to use keyboard stats. Opening classic view.");return false;
            }
            d.open(p,command.getName().equalsIgnoreCase("ctop")||args.length>0&&args[0].equalsIgnoreCase("top")?1:0);return true;
        }catch(Exception|LinkageError e){d.close(p);plugin.getLogger().log(Level.WARNING,"Keyboard dashboard failed; opening classic view",e);return false;}
    }
    private void open(Player p,int tab)throws Exception{
        p.closeInventory(); Session s=new Session(p,tab);s.origin=p.getLocation().clone();sessions.put(p.getUniqueId(),s);lock(s);s.mask=mask(p.getCurrentInput());s.previous=s.mask;s.armed=s.mask==0;
        Location eye=p.getEyeLocation();Vector forward=eye.getDirection().normalize();double yaw=Math.toRadians(eye.getYaw());
        Vector right=new Vector(-Math.cos(yaw),0,-Math.sin(yaw)); Vector up=right.clone().crossProduct(forward).normalize();
        s.fullscreen=plugin.getConfig().getBoolean("appearance.java-fullscreen-dashboard",true);
        s.scale=s.fullscreen?FULLSCREEN_SCALE:PANEL_SCALE;
        double dist=s.fullscreen?1.0:4.0;float scale=s.scale;
        Location anchor=eye.clone().add(forward.clone().multiply(dist)).add(up.clone().multiply(-1.60*scale/PANEL_SCALE));
        if(s.fullscreen)spawnBackdrop(s,eye,forward);
        s.anchor=anchor; s.portraits=plugin.getConfig().getBoolean("appearance.java-leaderboard-portraits",true);
        Component art=render(s);
        s.panel=anchor.getWorld().spawn(anchor,TextDisplay.class,e->{
            e.setPersistent(false);e.setGravity(false);e.setVisibleByDefault(false);e.setBillboard(Display.Billboard.CENTER);
            e.setAlignment(TextDisplay.TextAlignment.LEFT);e.setLineWidth(440);e.setDefaultBackground(false);e.setBackgroundColor(Color.fromARGB(0,10,17,31));
            e.setShadowed(false);e.setSeeThrough(!s.fullscreen);e.setBrightness(new Display.Brightness(15,15));e.setViewRange(4f);
            e.setDisplayWidth(0f);e.setDisplayHeight(0f);e.setTextOpacity((byte)-1);
            org.bukkit.util.Transformation t=e.getTransformation();t.getScale().set(scale,scale,scale);e.setTransformation(t);e.text(art);
        });
        s.last=art;p.showEntity(plugin,s.panel);updateHeads(s);
        p.sendMessage("§9Convergence §7» W/S scroll | A/D category | Space select / your rank | Shift exit. /cstats classic for the old menu.");
    }
    /** A private, oversized opaque bitmap plane behind the text and skull displays.
     *  This is world-space rendering, not a client-side Screen. */
    private void spawnBackdrop(Session s,Location eye,Vector forward){
        Location at=eye.clone().add(forward.clone().multiply(1.20));
        s.backdrop=at.getWorld().spawn(at,TextDisplay.class,e->{
            e.setPersistent(false);e.setGravity(false);e.setVisibleByDefault(false);e.setBillboard(Display.Billboard.CENTER);
            e.setAlignment(TextDisplay.TextAlignment.CENTER);e.setLineWidth(2000);e.setDefaultBackground(false);e.setBackgroundColor(Color.fromARGB(0,0,0,0));
            e.setShadowed(false);e.setSeeThrough(false);e.setBrightness(new Display.Brightness(15,15));e.setViewRange(4f);
            e.setDisplayWidth(0f);e.setDisplayHeight(0f);e.setTextOpacity((byte)-1);
            org.bukkit.util.Transformation t=e.getTransformation();t.getScale().set(s.scale,s.scale,s.scale);e.setTransformation(t);e.text(glyph(0xE600));
        });
        s.player.showEntity(plugin,s.backdrop);
    }
    private void lock(Session s){
        for(Attribute a:new Attribute[]{Attribute.MOVEMENT_SPEED,Attribute.JUMP_STRENGTH}){
            AttributeInstance ai=s.player.getAttribute(a);if(ai==null)throw new IllegalStateException("Missing movement attribute");
            AttributeModifier modifier=new AttributeModifier(new NamespacedKey("convergence_stats","dashboard_lock"),-1.0,AttributeModifier.Operation.MULTIPLY_SCALAR_1);
            ai.addTransientModifier(modifier);s.locks.put(ai,modifier);
        }
        s.player.setVelocity(new Vector(0,0,0));
    }
    private void close(Player p){Session s=sessions.remove(p.getUniqueId());if(s!=null){
        for(var entry:s.locks.entrySet())try{entry.getKey().removeModifier(entry.getValue());}catch(RuntimeException|LinkageError ex){plugin.getLogger().log(Level.WARNING,"Could not release dashboard attribute",ex);}
        s.locks.clear();clearHeads(s);if(s.panel!=null)s.panel.remove();if(s.backdrop!=null)s.backdrop.remove();
    }}
    private boolean hold(Session s){
        Player p=s.player;Location now=p.getLocation();
        if(!Objects.equals(now.getWorld(),s.origin.getWorld())||p.isFlying()||p.isInsideVehicle()||p.isSwimming()||p.isGliding()||now.distanceSquared(s.origin)>4.0)return false;
        if(now.distanceSquared(s.origin)>0.0004){
            p.setVelocity(new Vector(0,0,0));s.correcting=true;
            try{if(!p.teleport(s.origin.clone(),PlayerTeleportEvent.TeleportCause.PLUGIN))return false;}
            finally{s.correcting=false;}
        }
        return true;
    }
    private void clearHeads(Session s){for(int i=0;i<VISIBLE;i++)removeHead(s,i);}
    private void removeHead(Session s,int i){if(s.heads[i]!=null)s.heads[i].remove();s.heads[i]=null;s.headIds[i]=null;}
    private ItemStack portrait(Session s,UUID id){
        ItemStack cached=s.skinCache.get(id);if(cached!=null)return cached;
        ItemStack stack=new ItemStack(Material.PLAYER_HEAD);
        if(stack.getItemMeta() instanceof SkullMeta meta){meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));meta.setItemModel(new NamespacedKey("convergence_stats","leaderboard_face"));stack.setItemMeta(meta);}
        if(s.skinCache.size()>=64)s.skinCache.clear();s.skinCache.put(id,stack);return stack;
    }
    private void updateHeads(Session s)throws Exception{
        if(!s.portraits||s.tab==0){clearHeads(s);return;}
        List<Row> list=rows(s);
        try {
            for(int i=0;i<VISIBLE;i++){
                int index=s.first+i;UUID id=index<list.size()?list.get(index).skin():null;
                if(id==null){removeHead(s,i);continue;}
                if(s.heads[i]!=null&&s.heads[i].isValid()&&id.equals(s.headIds[i]))continue;
                ItemStack stack=portrait(s,id);
                if(s.heads[i]!=null&&s.heads[i].isValid())s.heads[i].setItemStack(stack);
                else {
                    final float unit=0.025f*s.scale;
                    final float x=(64f+1f-WIDTH/2f)*unit;
                    final float y=(219f-(70f+i*30f+(s.fullscreen?5.5f:4f)))*unit;
                    s.heads[i]=s.anchor.getWorld().spawn(s.anchor,ItemDisplay.class,e->{
                        e.setPersistent(false);e.setGravity(false);e.setVisibleByDefault(false);e.setBillboard(Display.Billboard.CENTER);
                        e.setBrightness(new Display.Brightness(15,15));e.setViewRange(4f);e.setDisplayWidth(0f);e.setDisplayHeight(0f);
                        e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);e.setItemStack(stack);
                        org.bukkit.util.Transformation t=e.getTransformation();float factor=s.scale/PANEL_SCALE;
                        t.getTranslation().set(x,y,0.08f*factor);
                        float headScale=(s.fullscreen?0.42f:0.46f)*factor;
                        t.getScale().set(headScale,headScale,headScale);t.getRightRotation().rotationY((float)Math.PI);e.setTransformation(t);
                    });s.player.showEntity(plugin,s.heads[i]);
                }s.headIds[i]=id;
            }
        }catch(Exception|LinkageError e){clearHeads(s);s.portraits=false;plugin.getLogger().log(Level.WARNING,"Player portraits unavailable; using category icons",e);Component fallback=render(s);s.panel.text(fallback);s.last=fallback;}
    }
    private static int mask(Input i){return (i.isForward()?1:0)|(i.isBackward()?2:0)|(i.isLeft()?4:0)|(i.isRight()?8:0)|(i.isJump()?16:0)|(i.isSneak()?32:0);}
    @EventHandler public void input(PlayerInputEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null)s.mask=mask(e.getInput());}
    private void tick(){
        for(Session s:new ArrayList<>(sessions.values()))try {
            Player p=s.player;if(!p.isOnline()||p.isDead()||s.panel==null||!s.panel.isValid()||(s.fullscreen&&(s.backdrop==null||!s.backdrop.isValid()))||++s.age>6000||++s.idle>1800){close(p);continue;}
            if(!hold(s)){close(p);continue;}
            if(!s.armed){if(s.mask==0){s.armed=true;s.previous=0;}continue;}
            if((s.mask&32)!=0){close(p);continue;}
            int pressed=s.mask&~s.previous;
            if(s.mask!=s.previous){s.held=0;s.idle=0;}else s.held++;
            int repeated=(s.held>=8&&(s.held-8)%3==0)?s.mask&3:0;
            boolean changed=false;
            if((pressed&4)!=0){s.tab=Math.floorMod(s.tab-1,TABS.length);s.selected=s.first=0;changed=true;}
            else if((pressed&8)!=0){s.tab=(s.tab+1)%TABS.length;s.selected=s.first=0;changed=true;}
            else if((pressed&16)!=0){if(s.tab==0){int t=STAT_TABS[Math.min(8,s.selected)];if(t!=0){s.tab=t;s.selected=s.first=0;}}else {List<Row> rr=rows(s);int own=0;for(int i=0;i<rr.size();i++)if(rr.get(i).own()){own=i;break;}s.selected=s.selected==own?0:own;}changed=true;}
            else if(((pressed|repeated)&1)!=0){s.selected=Math.max(0,s.selected-1);changed=true;}
            else if(((pressed|repeated)&2)!=0){s.selected=Math.min(Math.max(0,rows(s).size()-1),s.selected+1);changed=true;}
            s.previous=s.mask;
            if(changed||s.age%20==0){if(changed)s.idle=0;Component next=render(s);if(!next.equals(s.last)){s.panel.text(next);s.last=next;}updateHeads(s);}
        }catch(Exception|LinkageError e){close(s.player);plugin.getLogger().log(Level.WARNING,"Closing failed keyboard dashboard",e);s.player.sendMessage("§cStats menu closed. Use /cstats classic.");}
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void movement(PlayerMoveEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null&&!(e instanceof PlayerTeleportEvent))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void teleport(PlayerTeleportEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null&&!s.correcting)close(e.getPlayer());}
    @EventHandler public void quit(PlayerQuitEvent e){close(e.getPlayer());}
    @EventHandler public void death(PlayerDeathEvent e){close(e.getEntity());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void hurt(EntityDamageEvent e){if(e.getEntity() instanceof Player p)close(p);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void attack(EntityDamageByEntityEvent e){if(e.getDamager() instanceof Player p&&sessions.containsKey(p.getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void interact(PlayerInteractEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void interactEntity(PlayerInteractEntityEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void drop(PlayerDropItemEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void swap(PlayerSwapHandItemsEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void inventory(InventoryOpenEvent e){if(e.getPlayer() instanceof Player p)close(p);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void command(PlayerCommandPreprocessEvent e){String cmd=e.getMessage().split(" ",2)[0].toLowerCase(Locale.ROOT);if(!Set.of("/cstats","/ctop","/stats","/profile","/dashboard","/mystats","/leaderboards","/rankings","/convergencestats:cstats","/convergencestats:ctop").contains(cmd))close(e.getPlayer());}
    private record Row(String number,String name,String value,int icon,int badge,boolean own,UUID skin){}
    private Object snapshot(Player p)throws Exception{return getSnapshot.invoke(plugin,p,provider.invoke(plugin));}
    private String str(Method m,Object target,Object... args)throws Exception{return String.valueOf(m.invoke(target,args));}
    private String val(Method m,Object s)throws Exception{return str(count,null,m.invoke(s));}
    @SuppressWarnings("unchecked") private List<?> list(int tab)throws Exception{return ((Map<Object,List<?>>)rankings.get(plugin)).getOrDefault(categories[tab-1],List.of());}
    private List<Row> rows(Session s)throws Exception{
        Player p=s.player;List<Row> out=new ArrayList<>();Object me=snapshot(p);
        if(s.tab==0){String[] values={str(money,plugin,snapBalance.invoke(me)),val(snapKills,me),val(snapDeaths,me),str(ratio,null,me),str(duration,null,snapTicks.invoke(me)),val(snapMobs,me),Integer.toString(p.getLevel()),Bukkit.getOnlinePlayers().size()+" / 2026",str(rank,plugin,categories[0],p.getUniqueId())};
            for(int i=0;i<9;i++)out.add(new Row(String.format(Locale.ROOT,"%02d",i+1),STAT_NAMES[i],values[i],STAT_ICONS[i],0,false,null));
        }else{
            List<?> list=list(s.tab);Object c=categories[s.tab-1];boolean shown=false;
            for(int i=0;i<Math.min(10,list.size());i++){Object snap=list.get(i);boolean self=p.getUniqueId().equals(snapId.invoke(snap));shown|=self;out.add(new Row("#"+(i+1),str(snapName,snap),str(display,plugin,c,snap),TAB_ICONS[s.tab],i<3?i+1:0,self,(UUID)snapId.invoke(snap)));}
            // The player's live value and true cached rank are available even outside the top ten.
            if(!shown)out.add(new Row("YOU",p.getName(),str(display,plugin,c,me),TAB_ICONS[s.tab],0,true,p.getUniqueId()));
        }return out;
    }
    private static String clean(String text,int n){String x=text.replaceAll("(?i)§x(?:§[0-9a-f]){6}","").replaceAll("§.","").replaceAll("[^ -~]","?");return x.length()>n?x.substring(0,Math.max(0,n-3))+"...":x;}
    private static Component glyph(int cp){return Component.text(String.valueOf((char)cp),TextColor.color(0xffffff)).font(FONT);}
    private static Component text(String s,int c){return Component.text(s,TextColor.color(c)).font(FONT);}
    private static final class Line {
        Component c;int pos;
        Line(int art){c=glyph(art);pos=WIDTH;}
        void at(int x){int d=x-pos;if(d!=0){if(d<-400||d>400)throw new IllegalArgumentException("spacing "+d);c=c.append(glyph(0xE000+d+400));pos=x;}}
        void label(int x,String s,int color,int max){at(x);s=clean(s,max);c=c.append(text(s,color));pos+=s.length()*7;}
        void icon(int x,int cp){at(x);c=c.append(glyph(cp));pos+=17;}
        void small(int x,int cp){at(x);c=c.append(glyph(cp+0x20));pos+=11;}
        Component finish(){at(WIDTH);return c;}
    }
    private Component render(Session s)throws Exception{
        List<Row> rows=rows(s);int last=Math.max(0,rows.size()-1);s.selected=Math.max(0,Math.min(last,s.selected));s.first=Math.max(0,Math.min(Math.max(0,rows.size()-VISIBLE),s.first));
        if(s.selected<s.first)s.first=s.selected;else if(s.selected>=s.first+VISIBLE)s.first=s.selected-VISIBLE+1;
        List<Component> lines=new ArrayList<>();Line head=new Line(0xE400);head.label(10,"CONVERGENCE",BLUE,14);head.label(110,"RANKINGS",WHITE,12);String player=clean(s.player.getName(),17);head.label(366-player.length()*7,player,WHITE,17);lines.add(head.finish());
        Line tabs=new Line(0xE410+s.tab);String[] shortTabs={"Me","Wealth","Kills","Death","Time","Mobs"};for(int i=0;i<6;i++){int x=7+62*i;tabs.small(x,TAB_ICONS[i]);tabs.label(x+12,shortTabs[i],i==s.tab?WHITE:MUTED,6);}lines.add(tabs.finish());
        Line info=new Line(0xE401);info.label(10,s.tab==0?"PERSONAL PROFILE":TABS[s.tab].toUpperCase(Locale.ROOT)+" / TOP 10",BLUE,22);String status=clean(s.tab==0?"LIVE STATS":str(scanStatus,plugin),20);info.label(365-status.length()*7,status,MUTED,20);lines.add(info.finish());
        for(int i=0;i<VISIBLE;i++){int index=s.first+i;if(index>=rows.size()){Line blank=new Line(0xE402);blank.label(103,"-",MUTED,1);lines.add(blank.finish());continue;}
            Row r=rows.get(index);boolean selected=index==s.selected;int art=selected?0xE403:r.own?0xE407:r.badge==1?0xE404:r.badge==2?0xE405:r.badge==3?0xE406:0xE402;
            boolean portrait=s.portraits&&r.skin()!=null;
            if(selected && r.badge>0)art=0xE430+r.badge;
            Line row=new Line(portrait?art+0x20:art);row.label(11,r.number,r.badge==1?GOLD:r.badge==2?SILVER:r.badge==3?BRONZE:BLUE,5);if(!portrait)row.icon(56,r.icon);
            String value=clean(r.value,19);int valueX=365-value.length()*7;int maxName=Math.min(20,Math.max(3,(valueX-103-12)/7));row.label(103,r.name+(r.own?" *":""),WHITE,maxName);row.label(valueX,value,selected?WHITE:BLUE,19);lines.add(row.finish());}
        Line own=new Line(0xE408);String rankText=clean(str(rank,plugin,categories[s.tab==0?0:s.tab-1],s.player.getUniqueId()),23);own.label(10,s.tab==0?"YOUR WEALTH RANK":"YOUR RANK",BLUE,20);own.label(365-rankText.length()*7,rankText,WHITE,23);lines.add(own.finish());
        Line footer=new Line(0xE409);footer.label(10,"W/S Scroll  A/D Tabs  Space "+(s.tab==0?"Open":"You")+"  Shift Exit",MUTED,47);lines.add(footer.finish());
        Component out=Component.text("");for(int i=0;i<lines.size();i++){if(i>0)out=out.append(Component.text(i>=3&&i<=7?"\n\n\n":"\n\n").font(FONT));out=out.append(lines.get(i));}return out;
    }
}
