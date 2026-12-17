package org.convergence.menu;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;

public final class ConvergenceMenu extends JavaPlugin implements Listener {
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Object> pendingJoins = new HashMap<>();
    private final Set<UUID> graphicsReady = new HashSet<>();
    private final Map<UUID,Object> bedrockForms = new HashMap<>();
    private volatile boolean acceptingForms = true;
    // A detected Bedrock client never enters the Java camera or pack-wait path.
    private static final UUID PACK_ID=UUID.fromString("e9a98236-f857-48cc-afd3-d7034a71d46c");
    private static final String[] GRAPHIC_TITLES={"PLAY SURVIVAL","SERVER GUIDE","SERVER STORE","DISCORD"};
    private record Entry(String title, String subtitle, String command) {}
    private static final class Session {
        final Location camera; final List<Entry> entries; final List<TextDisplay> panels=new ArrayList<>();
        TextDisplay cameraAnchor; Location eye; int lockTicks, attachWait; boolean internalTeleport;
        int selected, ticks; String lastText; int spawnedAt; boolean publicTest; boolean forward, backward, jump, closing; long opened = System.nanoTime();
        Session(Location c, List<Entry> e) { camera=c; entries=e; }
    }
    @Override public void onEnable() {
        acceptingForms=true;
        saveDefaultConfig();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                Session s=sessions.get(p.getUniqueId());
                if(s==null || s.closing) continue;
                if(p.getGameMode()!=GameMode.SPECTATOR) { close(p); continue; }
                try {
                if(!maintainCamera(p,s)){close(p);p.sendMessage("§cCamera lock failed; your menu was closed safely.");continue;}
                // Enforce the camera every tick; retain the five-tick render cadence.
                ++s.lockTicks;
                // Do not render from the player's feet or before the actual camera is attached.
                if(!Objects.equals(p.getSpectatorTarget(),s.cameraAnchor))continue;
                if(s.lockTicks%5!=0 && !s.panels.isEmpty())continue;
                s.ticks += 5;
                // Re-create early displays even if the server reports them as tracked:
                // clients may have discarded the first spawn while loading chunks.
                if(s.panels.isEmpty() || s.panels.stream().anyMatch(d->!d.isValid()) ||
                    (!s.publicTest && (s.ticks==5 || s.ticks==15 || s.ticks==35))) spawnPanel(p,s);
                if(s.ticks%10==0 && s.panels.stream().anyMatch(d->!d.isTrackedBy(p))){
                    for(TextDisplay d:s.panels)p.showEntity(this,d);
                    if(s.ticks-s.spawnedAt>=80){
                        getLogger().warning("Graphical menu displays not tracked for "+p.getName()+"; closing menu safely.");
                        close(p); p.sendMessage("§eGraphical menu could not render. Try /cmenu again or contact staff."); continue;
                    }
                }
                render(s);
                } catch(Exception | LinkageError ex){getLogger().log(Level.WARNING,"Menu display update failed",ex);close(p);p.sendMessage("§cMenu failed; check server console.");}
            }
        }, 1L, 1L);
        getLogger().info("ConvergenceMenu enabled. Set a camera with /cmenu setcamera.");
        for(Player p:Bukkit.getOnlinePlayers()) if(Files.exists(recovery(p))) restore(p);
    }
    @Override public void onDisable() {
        acceptingForms=false;bedrockForms.clear();
        for(Player p:Bukkit.getOnlinePlayers()) if(sessions.containsKey(p.getUniqueId())) close(p);
    }
    private static double angle(float a,float b){ return Math.abs(Math.IEEEremainder(a-b,360)); }
    private Path recovery(Player p){return getDataFolder().toPath().resolve("recovery").resolve(p.getUniqueId()+".properties");}
    private static void saveLocation(Properties a,Location l) {
        a.setProperty("world",l.getWorld().getName()); a.setProperty("x",Double.toString(l.getX())); a.setProperty("y",Double.toString(l.getY())); a.setProperty("z",Double.toString(l.getZ())); a.setProperty("yaw",Float.toString(l.getYaw())); a.setProperty("pitch",Float.toString(l.getPitch()));
    }
    private boolean snapshot(Player p) {
        Path file=recovery(p); if(Files.exists(file)) return false;
        Properties a=new Properties(); saveLocation(a,p.getLocation()); a.setProperty("mode",p.getGameMode().name()); a.setProperty("allowFlight",Boolean.toString(p.getAllowFlight())); a.setProperty("flying",Boolean.toString(p.isFlying()));
        try { Files.createDirectories(file.getParent()); Path tmp=Files.createTempFile(file.getParent(),"snapshot-",".tmp"); try(OutputStream out=Files.newOutputStream(tmp)){a.store(out,"ConvergenceMenu return state");} Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING); return true; }
        catch(IOException e){getLogger().log(Level.WARNING,"Could not save return state",e);return false;}
    }
    private boolean restore(Player p) {
        Path file=recovery(p); if(!Files.exists(file))return true;
        Properties a=new Properties();
        try(InputStream in=Files.newInputStream(file)){a.load(in);}catch(IOException e){getLogger().log(Level.SEVERE,"Cannot read return state for "+p.getName(),e);return false;}
        try {
            GameMode mode=GameMode.valueOf(a.getProperty("mode"));
            if(p.getGameMode()==GameMode.SPECTATOR)p.setSpectatorTarget(null);
            World world=Bukkit.getWorld(a.getProperty("world"));
            boolean teleported=world!=null && p.teleport(new Location(world,Double.parseDouble(a.getProperty("x")),Double.parseDouble(a.getProperty("y")),Double.parseDouble(a.getProperty("z")),Float.parseFloat(a.getProperty("yaw")),Float.parseFloat(a.getProperty("pitch"))));
            if(!teleported) { // Never restore survival at an arbitrary cinematic camera position.
                Location fallback=Bukkit.getWorlds().get(0).getSpawnLocation();
                if(!p.teleport(fallback)){p.sendMessage("§cReturn teleport blocked. Please contact staff; your return state was retained.");return false;}
            }
            p.setGameMode(mode);
            if(p.getGameMode()!=mode){p.sendMessage("§cYour game mode could not be restored. Contact staff.");return false;}
            p.setAllowFlight(Boolean.parseBoolean(a.getProperty("allowFlight")));
            p.setFlying(p.getAllowFlight() && Boolean.parseBoolean(a.getProperty("flying")));
            p.saveData(); Files.deleteIfExists(file); return true;
        } catch(Exception e){getLogger().log(Level.SEVERE,"Cannot restore "+p.getName(),e);return false;}
    }
    private List<Entry> entries(){
        List<Entry> result=new ArrayList<>();
        for(Map<?,?> m:getConfig().getMapList("entries")) {
            if(m.get("title")==null) continue;
            result.add(new Entry(String.valueOf(m.get("title")),m.get("subtitle")==null?"":String.valueOf(m.get("subtitle")),m.get("command")==null?"":String.valueOf(m.get("command"))));
            if(result.size()==6)break;
        }
        if(result.isEmpty())result.add(new Entry("PLAY SURVIVAL","Enter the world", ""));
        return result;
    }
    private Location camera(){
        World w=Bukkit.getWorld(getConfig().getString("camera.world","")); if(w==null)return null;
        return new Location(w,getConfig().getDouble("camera.x"),getConfig().getDouble("camera.y"),getConfig().getDouble("camera.z"),(float)getConfig().getDouble("camera.yaw"),(float)getConfig().getDouble("camera.pitch"));
    }
    private boolean serverPackMode(){return true;}
    private boolean requiredServerPackConfigured(){
        return Bukkit.isResourcePackRequired() && !Bukkit.getResourcePack().isBlank();
    }
    private String reportedPackStatus(Player p){
        var status=p.getResourcePackStatus();
        return status==null?"NOT_REPORTED":status.name();
    }
    private boolean readyForGraphics(Player p){
        if(!requiredServerPackConfigured())return false;
        if(graphicsReady.contains(p.getUniqueId()))return true;
        String status=reportedPackStatus(p);
        if(status.equals("SUCCESSFULLY_LOADED"))return true;
        // The required server.properties pack is negotiated in CONFIGURATION,
        // before a Player joins. Paper may not copy that status to the play
        // phase. In explicitly configured server-pack mode, treat an absent
        // status as ready after entering the world, not as an endless wait.
        // Do not ignore a reported failure or an in-progress play-phase load.
        return status.equals("NOT_REPORTED") && requiredServerPackConfigured();
    }
    private boolean routeBedrock(Player p, boolean show) {
        try {
            BedrockForms.Endpoint endpoint=BedrockForms.detect(p.getUniqueId());
            if(endpoint==null)return false;
            if(show && getConfig().getBoolean("bedrock.enabled",true))openBedrock(p,endpoint);
            return true;
        }catch(Exception|LinkageError ex){
            // If edition detection breaks, do not risk locking a Bedrock player.
            getLogger().log(Level.WARNING,"Bedrock detection/form failed for "+p.getName()+"; skipping menu",ex);
            if(show)p.sendMessage("§7Convergence menu unavailable. You can play normally.");
            return true;
        }
    }
    private void openBedrock(Player p,BedrockForms.Endpoint endpoint) throws ReflectiveOperationException {
        UUID id=p.getUniqueId();
        pendingJoins.remove(id);
        if(bedrockForms.containsKey(id))return;
        if(Files.exists(recovery(p))&&!restore(p))return;
        List<Entry> choices=List.copyOf(entries());
        List<String> labels=new ArrayList<>(),icons=new ArrayList<>();
        boolean custom=getConfig().getBoolean("bedrock.custom-logo",false);
        for(int i=0;i<choices.size();i++){
            Entry e=choices.get(i);
            labels.add("§f"+e.title()+"§r\n§7"+e.subtitle());
            icons.add(custom&&i==0?"textures/convergence_menu/logo":"");
        }
        Object token=new Object();bedrockForms.put(id,token);
        boolean sent=false;
        try {
            sent=endpoint.send(id,"§b§lCONVERGENCE SMP§r",getConfig().getString("tagline","A world where the forgotten return.")+"\n\n§7Choose an option to continue.",labels,icons,
                index->formCallback(()->{
                    if(!p.isOnline()||!bedrockForms.remove(id,token))return;
                    if(index<0||index>=choices.size()||!p.hasPermission("convergencemenu.use"))return;
                    String cmd=choices.get(index).command().trim();
                    sound(p,"minecraft:block.amethyst_block.chime",0.7f,1.35f);
                    if(!cmd.isEmpty())MenuLinks.execute(p,cmd.startsWith("/")?cmd.substring(1):cmd);
                }),()->formCallback(()->bedrockForms.remove(id,token)));
        }finally{if(!sent)bedrockForms.remove(id,token);}
        if(!sent){p.sendMessage("§7Convergence menu unavailable. Use /cmenu to retry.");return;}
        // Never freeze Bedrock players. A lost response cannot block reopening forever.
        Bukkit.getScheduler().runTaskLater(this,()->bedrockForms.remove(id,token),2400L);
    }
    private void formCallback(Runnable action){
        if(!acceptingForms)return;
        try{Bukkit.getScheduler().runTaskLater(this,()->{if(acceptingForms)action.run();},1L);}
        catch(RuntimeException ignored){/* plugin stopped during network callback */}
    }
    private void open(Player p){
        if(routeBedrock(p,true))return;
        if(!readyForGraphics(p)){
            p.sendMessage("§7Convergence menu: resource pack not ready. Use /cmenu status for details.");return;
        }
        pendingJoins.remove(p.getUniqueId());
        if(sessions.containsKey(p.getUniqueId()))return;
        if(Files.exists(recovery(p))&&!restore(p))return;
        Location c=camera(); if(c==null){p.sendMessage("§dConvergence §8» §7No camera configured. Ask an admin to use /cmenu setcamera.");return;}
        if(p.isDead()||p.isInsideVehicle()||p.getGameMode()==GameMode.SPECTATOR){p.sendMessage("§7You cannot open the menu in your current state.");return;}
        List<Entry> menuEntries=entries();
        Session s=new Session(c,menuEntries);
        if(!graphicLayout(s)){p.sendMessage("§cGraphical menu needs the four original entries in their original order. Contact staff.");return;}
        if(!snapshot(p)){p.sendMessage("§cCould not safely save your position.");return;}
        sessions.put(p.getUniqueId(),s);
        try {
            p.setGameMode(GameMode.SPECTATOR);
            if(p.getGameMode()!=GameMode.SPECTATOR||!cameraTeleport(p,s,c))throw new IllegalStateException("Camera teleport or game mode rejected");
            s.eye=p.getEyeLocation().clone();
            createCameraAnchor(p,s);
            maintainCamera(p,s);
            // Render from the server immediately, without waiting for an input packet.
            if(Objects.equals(p.getSpectatorTarget(),s.cameraAnchor))spawnPanel(p,s);
            sound(p,"minecraft:block.amethyst_block.chime",0.6f,0.9f);
        }catch(Exception|LinkageError e){getLogger().log(Level.WARNING,"Menu open failed",e);close(p);p.sendMessage("§cMenu failed to open. Your return state has been restored if possible.");}
    }
    // An invisible, stationary entity supplies the actual client camera. Merely
    // cancelling PlayerMoveEvent cannot stop local mouse-look between packets.
    private void createCameraAnchor(Player p,Session s){
        if(s.cameraAnchor!=null){
            if(Objects.equals(p.getSpectatorTarget(),s.cameraAnchor)){s.internalTeleport=true;try{p.setSpectatorTarget(null);}finally{s.internalTeleport=false;}}
            s.cameraAnchor.remove();
        }
        Location eye=s.eye;
        // A non-living display has no head rotation or standing eye-height offset.
        // Spawn it at the actual intended eye position, with the saved yaw AND pitch.
        Location view=new Location(eye.getWorld(),eye.getX(),eye.getY(),eye.getZ(),s.camera.getYaw(),s.camera.getPitch());
        TextDisplay anchor=view.getWorld().spawn(view,TextDisplay.class,a->{
            a.setPersistent(false);a.setGravity(false);a.setVisibleByDefault(false);
            a.setText("");a.setDefaultBackground(false);a.setBackgroundColor(Color.fromARGB(0,0,0,0));
            a.setTextOpacity((byte)0);a.setDisplayWidth(0f);a.setDisplayHeight(0f);
            a.setViewRange(4f);
        });
        s.cameraAnchor=anchor;
        s.attachWait=0;
        p.showEntity(this,anchor);
    }
    private boolean cameraTeleport(Player p,Session s,Location to){
        s.internalTeleport=true;try{return p.teleport(to);}finally{s.internalTeleport=false;}
    }
    private boolean maintainCamera(Player p,Session s){
        if(s.cameraAnchor==null||!s.cameraAnchor.isValid())createCameraAnchor(p,s);
        TextDisplay a=s.cameraAnchor;
        if(!p.getWorld().equals(s.camera.getWorld())){
            if(!cameraTeleport(p,s,s.camera))return false;
        }
        if(Objects.equals(p.getSpectatorTarget(),a)){s.attachWait=0;return true;}
        // Wait until the anchor is tracked before sending the spectate packet.
        // Until then keep the player at the exact original cinematic viewpoint.
        if(a.isTrackedBy(p)){
            s.internalTeleport=true;
            try{p.setSpectatorTarget(a);}finally{s.internalTeleport=false;}
            if(Objects.equals(p.getSpectatorTarget(),a)){s.attachWait=0;return true;}
        }
        if(s.lockTicks%10==0)p.showEntity(this,a);
        Location l=p.getLocation();
        if(!l.getWorld().equals(s.camera.getWorld())||l.distanceSquared(s.camera)>0.0001||angle(l.getYaw(),s.camera.getYaw())>0.01||Math.abs(l.getPitch()-s.camera.getPitch())>0.01){
            if(!cameraTeleport(p,s,s.camera))return false;
        }
        // Fail open rather than trapping a player indefinitely without a camera.
        return ++s.attachWait<100;
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void stopSpectating(PlayerStopSpectatingEntityEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null&&!s.closing&&!s.internalTeleport)e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void startSpectating(PlayerStartSpectatingEntityEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null&&!s.closing&&!s.internalTeleport&&!Objects.equals(s.cameraAnchor,e.getNewSpectatorTarget()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void lockedTeleport(PlayerTeleportEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId());
        if(s==null||s.closing||s.internalTeleport)return;
        Location to=e.getTo();
        Location allowed=s.cameraAnchor==null?s.camera:s.cameraAnchor.getLocation();
        // Vanilla's spectating follow update may teleport to the camera entity.
        if(to==null||!Objects.equals(to.getWorld(),allowed.getWorld())||to.distanceSquared(allowed)>0.01)e.setCancelled(true);
    }
    private void clearPanels(Session s){
        for(TextDisplay d:s.panels)d.remove();
        s.panels.clear(); s.lastText=null;
    }
    private static double clamp(double v,double lo,double hi){return Double.isFinite(v)?Math.max(lo,Math.min(hi,v)):lo;}
    private void spawnPanel(Player p,Session s){
        clearPanels(s);
        Location c=s.camera;
        Vector forward=c.getDirection().normalize(); double yaw=Math.toRadians(c.getYaw());
        Vector right=new Vector(-Math.cos(yaw),0,-Math.sin(yaw));
        Vector up=right.clone().crossProduct(forward).normalize();
        Location eye=s.eye.clone();
        double distance=clamp(getConfig().getDouble("layout.distance",3.5),1.5,10);
        double horizontal=s.publicTest?0:clamp(getConfig().getDouble("layout.horizontal",-1.05),-distance*0.65,distance*0.65);
        double vertical=s.publicTest?0:clamp(getConfig().getDouble("layout.vertical",0),-distance*0.35,distance*0.35);
        float scale=(float)clamp(getConfig().getDouble("layout.scale",0.60),0.30,0.85);
        if(graphicLayout(s))scale=(float)clamp(scale*clamp(getConfig().getDouble("graphics.scale-multiplier",1.30),0.75,1.60),0.25,1.25);
        Location anchor=eye.clone().add(forward.clone().multiply(distance)).add(right.clone().multiply(horizontal)).add(up.clone().multiply(vertical));
        // Single text entity: the header, ALL rows and footer are sent together.
        // Anchor the bottom of the text block in the camera plane. Vanilla glyph
        // rows are about 10 px * 0.025 blocks per px before scaling.
        int lines=6+3*s.entries.size();
        double bottom=-lines*0.25*scale/2;
        // HD tiles are drawn around one shared baseline, rather than above it.
        if(hdLayout(s))bottom+=(uhdLayout(s)?140:92)*0.025*scale;
        addPanel(p,s,anchor.clone().add(up.clone().multiply(bottom)),scale);
        s.spawnedAt=s.ticks; render(s);
        for(TextDisplay d:s.panels)p.showEntity(this,d);
    }
    private void addPanel(Player p,Session s,Location location,float scale){
        TextDisplay d=location.getWorld().spawn(location,TextDisplay.class,entity->{
            entity.setPersistent(false); entity.setGravity(false); entity.setVisibleByDefault(s.publicTest);
            entity.setBillboard(Display.Billboard.CENTER); entity.setAlignment(TextDisplay.TextAlignment.LEFT);
            entity.setLineWidth(300); entity.setDefaultBackground(false);
            entity.setBackgroundColor(Color.fromARGB(216,16,11,24)); entity.setShadowed(true);
            entity.setSeeThrough(true); entity.setBrightness(new Display.Brightness(15,15));
            entity.setViewRange(4f);
            // Explicit, generous bounds for clients with entity/frustum culling.
            entity.setDisplayWidth(0f); entity.setDisplayHeight(0f);
            entity.setTextOpacity((byte)-1);
            org.bukkit.util.Transformation transform=entity.getTransformation();
            transform.getScale().set(scale,scale,scale); entity.setTransformation(transform);
            applyPanel(entity,s);
        });
        s.panels.add(d);
    }
    private void refresh(Player p,Session s,boolean publicTest){
        clearPanels(s);
        s.publicTest=publicTest;s.ticks=0;s.lastText=null;
        p.sendMessage(publicTest?"§eTesting a centered, publicly visible panel.":"§aRefreshing private menu panel.");
    }
    private void status(Player p,Session s){
        try {
            BedrockForms.Endpoint ep=BedrockForms.detect(p.getUniqueId());
            if(ep!=null){p.sendMessage("§7Edition=Bedrock, bridge="+ep.name()+", mode=native form, active="+bedrockForms.containsKey(p.getUniqueId()));return;}
        }catch(Exception|LinkageError ex){p.sendMessage("§cBedrock bridge unavailable; check console.");return;}
        p.sendMessage("§7Edition=Java");
        p.sendMessage("§7Server pack mode="+serverPackMode()+", required pack configured="+requiredServerPackConfigured()+", reported status="+reportedPackStatus(p)+", graphics ready="+readyForGraphics(p));
        if(s==null){p.sendMessage("§7Menu not open. Waiting="+pendingJoins.containsKey(p.getUniqueId()));return;}
        p.sendMessage("§dConvergenceMenu §7mode="+(s.publicTest?"public test":"graphics only")+", ticks="+s.ticks+", selected="+(s.selected+1));
        p.sendMessage("§7Graphics="+(uhdLayout(s)?"UHD bitmap":hdLayout(s)?"HD bitmap":"bitmap")+", Camera locked="+(s.cameraAnchor!=null&&Objects.equals(p.getSpectatorTarget(),s.cameraAnchor))+", anchor tracked="+(s.cameraAnchor!=null&&s.cameraAnchor.isTrackedBy(p)));
        if(!s.panels.isEmpty()){
            int tracked=0,visible=0; for(TextDisplay d:s.panels){if(d.isTrackedBy(p))tracked++;if(p.canSee(d))visible++;}
            Location l=s.panels.get(0).getLocation();p.sendMessage("§7Entries="+s.entries.size()+", Panels="+s.panels.size()+", canSee="+visible+", tracked="+tracked+", header="+String.format(Locale.ROOT,"%.2f, %.2f, %.2f",l.getX(),l.getY(),l.getZ()));
        }else p.sendMessage("§7No text entities currently present.");
        Location l=p.getEyeLocation();p.sendMessage("§7Eye="+String.format(Locale.ROOT,"%.2f, %.2f, %.2f yaw=%.1f pitch=%.1f",l.getX(),l.getY(),l.getZ(),l.getYaw(),l.getPitch()));
    }
    private boolean graphicLayout(Session s){
        if(s.entries.size()!=GRAPHIC_TITLES.length)return false;
        for(int i=0;i<GRAPHIC_TITLES.length;i++)if(!GRAPHIC_TITLES[i].equals(s.entries.get(i).title()))return false;
        return true;
    }
    private boolean hdLayout(Session s){return graphicLayout(s)&&getConfig().getBoolean("graphics.hd",true);}
    private boolean uhdLayout(Session s){return hdLayout(s)&&getConfig().getBoolean("graphics.uhd",true);}
    private String uhdText(Session s){
        StringBuilder b=new StringBuilder(); int start=0xE800+s.selected*16;
        for(int row=0;row<4;row++){
            for(int col=0;col<4;col++){
                if(col>0)b.append('\ue760');
                b.append((char)(start+4*row+col));
            }
            b.append(row<3?'\ue761':'\ue762');
        }
        String online=Bukkit.getOnlinePlayers().size()+" online";
        String index=String.format(Locale.ROOT,"%02d/%02d",s.selected+1,s.entries.size());
        b.append(online);
        b.append((char)(0xE900+Math.max(0,139-12-5*online.length()))).append(index);
        b.append((char)(0xE900+Math.max(0,177-139-5*index.length())));
        return b.toString();
    }
    private String hdText(Session s){
        int c=0xE740+s.selected*4;
        String count=Bukkit.getOnlinePlayers().size()+" online  ·  "+String.format(Locale.ROOT,"%02d/%02d",s.selected+1,s.entries.size());
        if(count.length()>27)count=count.substring(0,27);
        // Each tile advances 89 units; -1 removes the inter-glyph gap.
        // Rewind to draw the lower row, then return to x=12 for the footer.
        StringBuilder b=new StringBuilder();
        b.append((char)c).append('\ue760').append((char)(c+1)).append('\ue761')
         .append((char)(c+2)).append('\ue760').append((char)(c+3)).append('\ue762').append(count);
        b.append((char)(0xE900+Math.max(0,177-12-6*count.length())));
        return b.toString();
    }
    private void applyPanel(TextDisplay panel,Session s){
        if(!graphicLayout(s))throw new IllegalStateException("Graphical menu entries do not match the resource pack");
        panel.setBackgroundColor(Color.fromARGB(0,0,0,0));
        panel.setShadowed(false);
        if(uhdLayout(s)){
            panel.text(Component.text(uhdText(s)).font(Key.key("convergence_menu:menu_uhd")));
            return;
        }
        if(hdLayout(s)){
            panel.text(Component.text(hdText(s)).font(Key.key("convergence_menu:menu_hd")));
            return;
        }
        Component graphic=Component.text(String.valueOf((char)(0xE710+s.selected))).font(Key.key("convergence_menu:menu"));
        Component count=Component.text("\n   "+Bukkit.getOnlinePlayers().size()+" online   ·   "+(s.selected+1)+" / "+s.entries.size()).font(Key.key("minecraft:default"));
        panel.text(Component.empty().append(graphic).append(count));
    }
    @EventHandler public void packStatus(PlayerResourcePackStatusEvent e){
        if(!PACK_ID.equals(e.getID()))return;
        Player p=e.getPlayer(); String status=e.getStatus().name();
        if(status.equals("SUCCESSFULLY_LOADED"))graphicsReady.add(p.getUniqueId());
        else {
            graphicsReady.remove(p.getUniqueId());
            if(sessions.containsKey(p.getUniqueId()))close(p);
        }
    }
    private void render(Session s){
        if(s.panels.size()!=1)return;
        String state=s.selected+":"+Bukkit.getOnlinePlayers().size();
        if(state.equals(s.lastText))return;
        TextDisplay panel=s.panels.get(0);
        applyPanel(panel,s);
        s.lastText=state;
    }
    private void sound(Player p,String key,float vol,float pitch){if(getConfig().getBoolean("sounds",true))p.playSound(p.getLocation(),key,vol,pitch);}
    private boolean close(Player p){
        pendingJoins.remove(p.getUniqueId());
        Session s=sessions.remove(p.getUniqueId());
        if(s!=null){
            s.closing=true;
            try{if(p.getGameMode()==GameMode.SPECTATOR)p.setSpectatorTarget(null);}
            finally{if(s.cameraAnchor!=null)s.cameraAnchor.remove();clearPanels(s);}
        }
        return restore(p);
    }
    private void move(Player p,Session s,int delta){s.selected=Math.floorMod(s.selected+delta,s.entries.size());try{render(s);}catch(Exception|LinkageError e){getLogger().log(Level.WARNING,"Graphical menu update failed",e);close(p);return;}sound(p,"minecraft:ui.button.click",0.55f,1.3f);}
    private void select(Player p,Session s){
        String cmd=s.entries.get(s.selected).command().trim(); sound(p,"minecraft:block.amethyst_block.chime",0.7f,1.35f);
        if(MenuLinks.openJava(p,cmd))return; // Link dialogs do not exit the cinematic session.
        if(close(p)&&!cmd.isEmpty())MenuLinks.execute(p,cmd.startsWith("/")?cmd.substring(1):cmd);
    }
    @EventHandler public void input(PlayerInputEvent e){
        Player p=e.getPlayer();Session s=sessions.get(p.getUniqueId());if(s==null)return; Input i=e.getInput();
        boolean f=i.isForward(),b=i.isBackward(),j=i.isJump();boolean ready=System.nanoTime()-s.opened>350_000_000L;
        if(ready){if(f&&!s.forward)move(p,s,-1);else if(b&&!s.backward)move(p,s,1);}
        boolean select=ready&&j&&!s.jump;s.forward=f;s.backward=b;s.jump=j;if(select)select(p,s);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void movement(PlayerMoveEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId()); if(s==null||e instanceof PlayerTeleportEvent)return;
        e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void join(PlayerJoinEvent e){
        Player p=e.getPlayer(); Object token=new Object(); pendingJoins.put(p.getUniqueId(),token);
        // Paper normally emits the client-loaded event, including its own 60 tick timeout.
        // The extra fallback is guarded by the same token, so the menu never opens twice.
        Bukkit.getScheduler().runTaskLater(this,()->finishJoin(p,token),65L+joinDelay());
    }
    private long joinDelay(){return Math.max(1,Math.min(200,getConfig().getInt("join-delay-ticks",1)));}
    @EventHandler(priority=EventPriority.MONITOR) public void clientLoaded(PlayerClientLoadedWorldEvent e){
        Player p=e.getPlayer(); Object token=pendingJoins.get(p.getUniqueId());
        if(token!=null)Bukkit.getScheduler().runTaskLater(this,()->finishJoin(p,token),joinDelay());
    }
    private void finishJoin(Player p,Object token){
        if(!p.isOnline()||!pendingJoins.remove(p.getUniqueId(),token))return;
        if(Files.exists(recovery(p))&&!restore(p))return;
        if(!p.hasPermission("convergencemenu.use"))return;
        if(!getConfig().getBoolean("open-on-join",true))return;
        if(routeBedrock(p,true))return;
        if(camera()!=null){
            Object waitToken=new Object();pendingJoins.put(p.getUniqueId(),waitToken);
            waitForServerPack(p,waitToken,0);
        }
    }
    private void waitForServerPack(Player p,Object token,int elapsed){
        if(!p.isOnline()||pendingJoins.get(p.getUniqueId())!=token)return;
        if(!serverPackMode()||!getConfig().getBoolean("open-on-join",true)){
            pendingJoins.remove(p.getUniqueId(),token);return;
        }
        if(readyForGraphics(p)){
            // Do not cache an inferred result as an explicit client success.
            // A later reported failure must still be visible to diagnostics.
            if(pendingJoins.remove(p.getUniqueId(),token))open(p);
            return;
        }
        if(!requiredServerPackConfigured()){
            pendingJoins.remove(p.getUniqueId(),token);
            p.sendMessage("§eConvergence menu: required server pack is not configured.");
            getLogger().warning("Server pack mode needs a nonempty resource-pack URL and require-resource-pack=true in server.properties.");return;
        }
        // Never display the old menu while the required pack is loading. Fail
        // safely without locking the player if no success is reported in 60 s.
        if(elapsed>=1200){
            pendingJoins.remove(p.getUniqueId(),token);
            p.sendMessage("§eConvergence menu: resource pack not confirmed. Reconnect or use /cmenu after the pack loads.");
            getLogger().warning("Required server pack not confirmed for "+p.getName()+"; skipped automatic menu.");return;
        }
        Bukkit.getScheduler().runTaskLater(this,()->waitForServerPack(p,token,elapsed+5),5L);
    }
    @EventHandler public void quit(PlayerQuitEvent e){pendingJoins.remove(e.getPlayer().getUniqueId());graphicsReady.remove(e.getPlayer().getUniqueId());bedrockForms.remove(e.getPlayer().getUniqueId());if(sessions.containsKey(e.getPlayer().getUniqueId()))close(e.getPlayer());}
    @EventHandler(ignoreCancelled=true) public void damage(EntityDamageEvent e){if(e.getEntity() instanceof Player p&&sessions.containsKey(p.getUniqueId()))e.setCancelled(true);}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        String sub=args.length==0?"open":args[0].toLowerCase(Locale.ROOT);
        if(sub.equals("reload")){if(!sender.hasPermission("convergencemenu.admin")){sender.sendMessage("§cNo permission.");return true;}for(Player p:Bukkit.getOnlinePlayers())if(sessions.containsKey(p.getUniqueId()))close(p);bedrockForms.clear();reloadConfig();sender.sendMessage("§aConvergenceMenu reloaded.");return true;}
        if(!(sender instanceof Player p)){sender.sendMessage("Player only.");return true;}
        if(sub.equals("setcamera")||sub.equals("enablejoin")||sub.equals("disablejoin")){
            if(!p.hasPermission("convergencemenu.admin")){p.sendMessage("§cNo permission.");return true;}
            if(sessions.containsKey(p.getUniqueId())){p.sendMessage("§cClose the menu first.");return true;}
            if(sub.equals("setcamera")){Location l=p.getLocation();getConfig().set("camera.world",l.getWorld().getName());getConfig().set("camera.x",l.getX());getConfig().set("camera.y",l.getY());getConfig().set("camera.z",l.getZ());getConfig().set("camera.yaw",l.getYaw());getConfig().set("camera.pitch",l.getPitch());saveConfig();p.sendMessage("§aCamera saved. Use /cmenu to preview.");}
            else{getConfig().set("open-on-join",sub.equals("enablejoin"));saveConfig();p.sendMessage("§aAutomatic menu updated.");}return true;
        }
        Session s=sessions.get(p.getUniqueId());
        if(sub.equals("close")){bedrockForms.remove(p.getUniqueId());pendingJoins.remove(p.getUniqueId());if(s!=null||Files.exists(recovery(p)))close(p);return true;}
        if(!p.hasPermission("convergencemenu.use")){p.sendMessage("§cNo permission.");return true;}
        switch(sub){case "status"->status(p,s);case "refresh"->{if(s!=null)refresh(p,s,false);else {bedrockForms.remove(p.getUniqueId());if(!routeBedrock(p,true))p.sendMessage("§7Open the menu first.");}}case "hud","text"->p.sendMessage("§7Only the graphical menu is enabled.");case "testdisplay"->{if(!p.hasPermission("convergencemenu.admin"))p.sendMessage("§cNo permission.");else if(s!=null)refresh(p,s,true);else p.sendMessage("§7Open the menu first.");}case "graphics"->{if(s==null)open(p);else refresh(p,s,false);}case "pack"->p.sendMessage("§7The resource pack is distributed by server.properties.");case "open"->open(p);case "up"->{if(s!=null)move(p,s,-1);}case "down"->{if(s!=null)move(p,s,1);}case "select"->{if(s!=null)select(p,s);}default->p.sendMessage("§d/cmenu §7[open|close|up|down|select|status|refresh|graphics|testdisplay|setcamera|enablejoin|disablejoin|reload]");}return true;
    }
    @Override public List<String> onTabComplete(CommandSender s,Command c,String a,String[] args){if(args.length!=1)return List.of();List<String> options=new ArrayList<>(List.of("open","close","up","down","select","status","refresh","graphics"));if(s.hasPermission("convergencemenu.admin"))options.addAll(List.of("setcamera","enablejoin","disablejoin","reload","testdisplay"));return options.stream().filter(v->v.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();}
}
