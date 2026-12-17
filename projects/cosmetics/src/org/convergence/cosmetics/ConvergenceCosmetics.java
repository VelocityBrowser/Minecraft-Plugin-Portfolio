package org.convergence.cosmetics;

import java.io.*;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/** A private world-space wardrobe; real player equipment is never modified. */
public final class ConvergenceCosmetics extends JavaPlugin implements Listener {
    enum Slot { HEAD(0), CHEST(-.45), LEGS(-1.0), FEET(-1.48); final double defaultY; Slot(double y){defaultY=y;} static Slot read(String value){return value.equals("BACK")?CHEST:valueOf(value);} }
    record Cosmetic(String id,String title,Slot slot,String nexoId,String permission,double scale,double x,double y,double z,float yaw,ItemDisplay.ItemDisplayTransform transform,ItemStack stack) {}
    final Map<String,Cosmetic> catalog=new LinkedHashMap<>();
    private static final double MENU_SCALE=.75;
    private void loadCatalog(){
        catalog.clear();
        var section=getConfig().getConfigurationSection("cosmetics");
        if(section==null)return;
        var nexo=Bukkit.getPluginManager().getPlugin("Nexo");
        if(nexo==null){getLogger().warning("Nexo is not installed; wardrobe catalog will be empty.");return;}
        for(String id:section.getKeys(false))try{
            var c=section.getConfigurationSection(id);if(c==null||!c.getBoolean("enabled",true))continue;
            String item=c.getString("nexo-id",id);String slot=c.getString("slot","HEAD").toUpperCase(Locale.ROOT);
            Slot category=Slot.read(slot); boolean head=category==Slot.HEAD;
            Class<?> api=Class.forName("com.nexomc.nexo.api.NexoItems",true,nexo.getClass().getClassLoader());
            Object builder=api.getMethod("itemFromId",String.class).invoke(null,item);
            if(builder==null)throw new IllegalArgumentException("unknown Nexo item "+item);
            Object built=builder.getClass().getMethod("build").invoke(builder);
            if(!(built instanceof ItemStack stack)||stack.getType().isAir())throw new IllegalArgumentException("Nexo returned no item");
            stack=stack.clone();stack.setAmount(1);
            double scale=c.getDouble("scale",1);if(!Double.isFinite(scale)||scale<.05||scale>3)throw new IllegalArgumentException("scale must be .05–3");
            double x=c.getDouble("offset.x",0),y=c.getDouble("offset.y",category.defaultY),z=c.getDouble("offset.z",slot.equals("BACK")?-.24:0.0);
            float yaw=(float)c.getDouble("yaw",0);
            if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||Math.abs(x)>3||Math.abs(y)>3||Math.abs(z)>3||!Float.isFinite(yaw))throw new IllegalArgumentException("invalid offset/yaw");
            var transform=ItemDisplay.ItemDisplayTransform.valueOf(c.getString("transform",head?"HEAD":"NONE").toUpperCase(Locale.ROOT));
            String key=id.toLowerCase(Locale.ROOT);if(!key.matches("[a-z0-9_-]+"))throw new IllegalArgumentException("invalid cosmetic key");
            catalog.put(key,new Cosmetic(key,c.getString("name",id),category,item,c.getString("permission",""),scale,x,y,z,yaw,transform,stack));
        }catch(Exception|LinkageError e){getLogger().log(Level.WARNING,"Skipping cosmetic '"+id+"': "+e.getMessage(),e);}
        getLogger().info("Loaded "+catalog.size()+" Nexo cosmetics.");
    }
    record Outfit(Cosmetic head,Cosmetic chest,Cosmetic legs,Cosmetic feet) {
        Cosmetic get(Slot slot){return switch(slot){case HEAD->head;case CHEST->chest;case LEGS->legs;case FEET->feet;};}
        Outfit with(Slot slot,Cosmetic c){return switch(slot){case HEAD->new Outfit(c,chest,legs,feet);case CHEST->new Outfit(head,c,legs,feet);case LEGS->new Outfit(head,chest,c,feet);case FEET->new Outfit(head,chest,legs,c);};}
    }
    static final Outfit EMPTY=new Outfit(null,null,null,null);
    static final EquipmentSlot[] GEAR={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET,EquipmentSlot.HAND,EquipmentSlot.OFF_HAND};
    static final int WHITE=0xeaf4ff, BLUE=0x9acbff, GOLD=0xffd797, GREY=0x95a9c7;
    final Map<UUID,Outfit> outfits=new HashMap<>();
    final Map<UUID,Session> sessions=new HashMap<>();
    final Map<UUID,Worn> worn=new HashMap<>();
    final Set<UUID> mannequins=new HashSet<>();
    int ticks;
    final Map<UUID,Boolean> bedrockCache=new HashMap<>();
    record Hit(double x,double y,double w,double h,Runnable action) {}
    static class Worn { final EnumMap<Slot,ItemDisplay> displays=new EnumMap<>(Slot.class); Outfit current=EMPTY; final Set<UUID> viewers=new HashSet<>(); }
    static class Session {
        final Player p; final Location origin; final double zoom,modelScale,modelX,modelY; Location eye; final Vector forward,right; final List<Entity> all=new ArrayList<>(),page=new ArrayList<>();
        final List<Hit> hits=new ArrayList<>(); final Map<AttributeInstance,AttributeModifier> locks=new HashMap<>();
        Outfit pending; Slot category=Slot.HEAD; Mannequin model; final EnumMap<Slot,ItemDisplay> previews=new EnumMap<>(Slot.class); TextDisplay status;
        int age,lastClick=-20,driftTicks,invalidTicks,pageIndex; double cursorX=0,cursorY=0; TextDisplay cursor; boolean sneakReady,inputWarning,cameraActive,rotationReset; float yaw,lastMouseYaw,lastMousePitch; ArmorStand seat,rig; Location returnView; boolean closing; String stage="initialisation";
        Session(Player p,Outfit saved,double zoom,double previewScale,double modelX,double modelY){this.p=p;this.zoom=zoom;this.modelScale=previewScale*zoom;this.modelX=modelX;this.modelY=modelY;origin=p.getLocation().clone();eye=p.getEyeLocation().clone();eye.setPitch(0);forward=eye.getDirection().normalize();double a=Math.toRadians(eye.getYaw());right=new Vector(-Math.cos(a),0,-Math.sin(a));pending=saved;yaw=eye.getYaw()+180;}
        Location at(double x,double y,double d){Location l=eye.clone().add(forward.clone().multiply(d)).add(right.clone().multiply(x*MENU_SCALE*zoom)).add(new Vector(0,y*MENU_SCALE*zoom,0));l.setYaw(eye.getYaw());l.setPitch(0);return l;}
    }
    @Override public void onEnable(){saveDefaultConfig();loadCatalog();loadOutfits();Bukkit.getPluginManager().registerEvents(this,this);Bukkit.getScheduler().runTaskTimer(this,this::tick,1L,1L);HeadEquipment.start(this);}
    @Override public void onDisable(){for(Session s:new ArrayList<>(sessions.values()))close(s.p);for(Worn w:worn.values())removeWorn(w);worn.clear();HeadEquipment.stop();}
    private boolean bedrock(Player p){return bedrockCache.computeIfAbsent(p.getUniqueId(),id->detectBedrock(p));}
    private boolean detectBedrock(Player p){for(String[] a:new String[][]{{"Geyser-Spigot","org.geysermc.geyser.api.GeyserApi","api","isBedrockPlayer"},{"floodgate","org.geysermc.floodgate.api.FloodgateApi","getInstance","isFloodgatePlayer"}})try{var dep=Bukkit.getPluginManager().getPlugin(a[0]);if(dep==null)continue;Class<?> t=Class.forName(a[1],true,dep.getClass().getClassLoader());Object api=t.getMethod(a[2]).invoke(null);if(Boolean.TRUE.equals(t.getMethod(a[3],UUID.class).invoke(api,p.getUniqueId())))return true;}catch(Exception|LinkageError ignored){}return false;}
    private boolean allowed(Player p,Cosmetic c){return c==null||c.permission.isBlank()||p.hasPermission(c.permission);}
    private Outfit permitted(Player p,Outfit o){Outfit result=EMPTY;for(Slot slot:Slot.values())if(allowed(p,o.get(slot)))result=result.with(slot,o.get(slot));return result;}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){if(HeadEquipment.selfCommand(sender,args))return true;if(args.length==1&&args[0].equalsIgnoreCase("reload")){if(!sender.hasPermission("convergence.cosmetics.admin")){sender.sendMessage("§cNo permission.");return true;}for(Session s:new ArrayList<>(sessions.values()))close(s.p);for(Worn w:worn.values())removeWorn(w);worn.clear();reloadConfig();loadCatalog();outfits.clear();loadOutfits();sender.sendMessage("§aLoaded "+catalog.size()+" Nexo cosmetics.");return true;}if(!(sender instanceof Player p)){sender.sendMessage("Players only.");return true;}if(!p.hasPermission("convergence.cosmetics.use")){p.sendMessage("§cYou cannot use the wardrobe.");return true;}
        if(sessions.containsKey(p.getUniqueId())){close(p);return true;}if(args.length==1&&args[0].equalsIgnoreCase("clear")){if(save(p,EMPTY))p.sendMessage("§aCosmetics removed.");return true;}
        if(bedrock(p)){p.sendMessage("§7The wardrobe is currently Java-only.");return true;}
        if(!safe(p)){p.sendMessage("§7Stand on solid ground in an open area to open the wardrobe.");return true;}
        try{if(catalog.isEmpty()){loadCatalog();loadOutfits();}open(p);}catch(Obstructed e){close(p);p.sendMessage("§cWardrobe needs clear space in front of you. Face an open area and try again.");}catch(Exception|LinkageError e){Session failed=sessions.get(p.getUniqueId());String stage=failed==null?"initialisation":failed.stage;close(p);getLogger().log(Level.WARNING,"Wardrobe could not open at "+stage,e);p.sendMessage("§cWardrobe failed at "+stage+" ("+e.getClass().getSimpleName()+"). Check the server console.");}return true;}
    private static final class Obstructed extends RuntimeException {}
    private boolean safe(Player p){return p.isOnline()&&!p.isDead()&&p.isOnGround()&&!p.isInsideVehicle()&&!p.isFlying()&&!p.isSwimming()&&!p.isGliding()&&!p.isSleeping()&&p.getGameMode()!=GameMode.SPECTATOR;}
    private double layoutValue(String key,double fallback,double min,double max){double v=getConfig().getDouble(key,fallback);return Double.isFinite(v)?clamp(v,min,max):fallback;}
    private void open(Player p){p.closeInventory();Location returnView=p.getLocation().clone();Location level=returnView.clone();level.setPitch(0);if(!p.teleport(level))throw new IllegalStateException("Camera positioning was cancelled");Session s=new Session(p,permitted(p,outfits.getOrDefault(p.getUniqueId(),EMPTY)),HeadEquipment.menuZoom(layoutValue("layout.zoom",1.24,.8,1.4)),layoutValue("layout.character-scale",.50,.30,.57),layoutValue("layout.character-x",1.37,1.05,1.55),layoutValue("layout.character-y",-.70,-.80,-.50));
        s.returnView=returnView;
        // Validate the scene before attaching the private camera.
        for(double d=0.5;d<=4;d+=0.5)for(double x:new double[]{-1.55,-.53,0,1.28}){if(Math.abs(x)>d*.65+0.1)continue;if(!s.at(x,0,d).getBlock().isPassable())throw new Obstructed();}
        for(double y:new double[]{s.modelY,s.modelY+.40,s.modelY+.80,s.modelY+1.20})if(!s.at(s.modelX,y,4.03).getBlock().isPassable())throw new Obstructed();
        sessions.put(p.getUniqueId(),s);
        s.stage="movement lock";
        for(Attribute a:new Attribute[]{Attribute.MOVEMENT_SPEED,Attribute.JUMP_STRENGTH}){AttributeInstance ai=p.getAttribute(a);if(ai==null)throw new IllegalStateException("Movement attribute unavailable");AttributeModifier m=new AttributeModifier(new NamespacedKey("convergence_cosmetics","wardrobe_lock"),-1,AttributeModifier.Operation.MULTIPLY_SCALAR_1);ai.addTransientModifier(m);s.locks.put(ai,m);}p.setVelocity(new Vector(0,0,0));
        s.stage="camera rig";
        // The player stays in their normal game mode. A private non-controllable seat
        // keeps rotation packets flowing even when the client camera follows another entity.
        s.rig=priv(s,s.eye.clone().add(s.forward.clone().multiply(.32)),ArmorStand.class,a->{a.setInvisible(true);a.setMarker(true);a.setSilent(true);a.setRotation(s.eye.getYaw(),0);});
        s.eye=s.rig.getEyeLocation().clone();s.eye.setPitch(0);s.eye.setYaw(level.getYaw());
        s.seat=priv(s,s.origin.clone(),ArmorStand.class,a->{a.setInvisible(true);a.setSmall(true);a.setSilent(true);a.setRotation(level.getYaw(),0);});
        if(!s.seat.addPassenger(p))throw new IllegalStateException("Could not attach wardrobe seat");
        s.lastMouseYaw=level.getYaw();s.lastMousePitch=0;
        s.stage="character spawn";
        s.model=priv(s,s.at(s.modelX,s.modelY,4.03),Mannequin.class,m->{
            var scale=m.getAttribute(Attribute.SCALE);if(scale==null)throw new IllegalStateException("Mannequin scale attribute unavailable");scale.setBaseValue(s.modelScale);m.setImmovable(true);m.setSilent(true);m.setCustomNameVisible(false);
            // Mannequins are not mobs. Avoid mob-only pickup and equipment drop APIs.
            try{m.setCollidable(false);}catch(UnsupportedOperationException|IllegalArgumentException ignored){}
        });mannequins.add(s.model.getUniqueId());
        s.stage="character skin";s.model.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
        s.stage="character rotation";s.model.setRotation(s.yaw,0);s.model.setBodyYaw(s.yaw);
        s.stage="wardrobe background";
        priv(s,s.at(0,-1.45,4.35),TextDisplay.class,t->{display(t,(float)(.465*s.zoom));t.setAlignment(TextDisplay.TextAlignment.CENTER);t.setLineWidth(1000);t.setDefaultBackground(false);t.setBackgroundColor(Color.fromARGB(0,0,0,0));t.setShadowed(false);t.setSeeThrough(false);t.text(Component.text("\uE940",TextColor.color(0xffffff)).font(net.kyori.adventure.key.Key.key("convergence_cosmetics:wardrobe")));});
        s.stage="wardrobe labels";
        text(s,false,0,1.12,4.05,.92f,"CONVERGENCE  /  WARDROBE",BLUE,0xff182a45);
        text(s,false,1.27,-1.08,4.05,.60f,p.getName(),WHITE,0xe619263b);
        text(s,false,0,-1.42,4.05,.52f,"A / D Rotate   ·   Mouse Select   ·   Click   ·   Shift Close",GREY,0xe619263b);
        s.status=text(s,false,1.27,-1.27,4.05,.47f,"",GOLD,0xe619263b);s.stage="cosmetic tiles";refresh(s);s.stage="outfit preview";updatePreview(s);s.cursor=text(s,false,0,0,3.70,.88f,"↖",WHITE,0);s.cursor.setTeleportDuration(0);s.cursorX=0;s.cursorY=0;moveCursor(s);
        p.sendMessage("§9Convergence §7» Move the mouse pointer and click to preview. A/D rotate. Equip saves; Shift closes.");
    }
    private void base(Entity e){e.setPersistent(false);e.setGravity(false);e.setInvulnerable(true);}
    private <T extends Entity> T priv(Session s,Location at,Class<T> type,java.util.function.Consumer<? super T> init){T e=at.getWorld().spawn(at,type,v->{s.all.add(v);base(v);v.setVisibleByDefault(false);init.accept(v);});s.p.showEntity(this,e);return e;}
    private void display(Display d,float scale){d.setBillboard(Display.Billboard.CENTER);d.setBrightness(new Display.Brightness(15,15));d.setViewRange(2);var t=d.getTransformation();t.getScale().set(scale,scale,scale);d.setTransformation(t);}
    private TextDisplay text(Session s,boolean page,double x,double y,double d,float scale,String label,int color,int bg){TextDisplay e=priv(s,s.at(x,y,d),TextDisplay.class,t->{display(t,(float)(scale*.75*s.zoom));t.setAlignment(TextDisplay.TextAlignment.CENTER);t.setLineWidth(1000);t.setDefaultBackground(false);t.setBackgroundColor(Color.fromARGB(bg>>>24,(bg>>16)&255,(bg>>8)&255,bg&255));t.setShadowed(false);t.setSeeThrough(false);t.text(Component.text(label,TextColor.color(color)));});if(page)s.page.add(e);return e;}
    private void button(Session s,double x,double y,String name,int color,int bg,Runnable action){text(s,true,x,y,4,.62f,"  "+name+"  ",color,bg);s.hits.add(new Hit(x,y+.06,.25,.14,action));}
    private ItemStack icon(Cosmetic c){return c.stack.clone();}
    private void tile(Session s,double x,double y,Cosmetic c){boolean selected=s.pending.get(s.category)==c;boolean access=allowed(s.p,c);int bg=selected?0xff345d89:0xff1c304c;String name=c==null?"None":c.title;String state=selected?"SELECTED":access?"PREVIEW":"LOCKED";
        text(s,true,x,y-.23,3.86,.36f,HeadEquipment.tileLabel(name,state),selected?BLUE:access?WHITE:GREY,bg);
        if(c!=null){ItemDisplay e=priv(s,s.at(x,y+.18,4.04),ItemDisplay.class,i->{display(i,(float)(.26*s.zoom));i.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);i.setItemStack(icon(c));});s.page.add(e);}else text(s,true,x,y+.04,3.98,1.3f,"×",GREY,bg);
        s.hits.add(new Hit(x,y,.41,.30,()->{s.pending=s.pending.with(s.category,c);refresh(s);updatePreview(s);}));
    }
    private void refresh(Session s){for(Entity e:s.page){e.remove();s.all.remove(e);}s.page.clear();s.hits.clear();
        button(s,.64,.88,"↶",BLUE,0xff1c304c,()->rotate(s,-30));button(s,1.42,.88,"↷",BLUE,0xff1c304c,()->rotate(s,30));
        for(Slot slot:Slot.values()){
            double x=-1.48+slot.ordinal()*.49;boolean active=s.category==slot;
            text(s,true,x,.88,4,.48f," "+slot.name()+" ",active?WHITE:GREY,active?0xff345d89:0xff1c304c);
            s.hits.add(new Hit(x,.94,.24,.14,()->{s.category=slot;s.pageIndex=0;refresh(s);}));
        }
        List<Cosmetic> list=new ArrayList<>();for(Cosmetic c:catalog.values())if(c.slot==s.category)list.add(c);
        int pages=Math.max(1,(list.size()+3)/4);s.pageIndex=Math.max(0,Math.min(pages-1,s.pageIndex));
        if(list.isEmpty())text(s,true,-.75,.15,4.03,.54f,"No Nexo items configured",GREY,0xff1c304c);
        for(int i=s.pageIndex*4;i<Math.min(list.size(),s.pageIndex*4+4);i++){int j=i%4;tile(s,-1.20+(j%2)*.90,.34-(j/2)*.65,list.get(i));}
        button(s,-1.28,-.81,"<",BLUE,0xff1c304c,()->{s.pageIndex=Math.max(0,s.pageIndex-1);refresh(s);});
        button(s,-.76,-.81,"NONE",WHITE,0xff1c304c,()->{s.pending=s.pending.with(s.category,null);refresh(s);updatePreview(s);});
        button(s,-.24,-.81,">",BLUE,0xff1c304c,()->{s.pageIndex=Math.min(pages-1,s.pageIndex+1);refresh(s);});
        button(s,-1.20,-1.18,"EQUIP",GOLD,0xff254967,()->{if(!permitted(s.p,s.pending).equals(s.pending)){s.p.sendMessage("§cUnlock the selected cosmetics before equipping them.");return;}if(save(s.p,s.pending)){s.p.sendMessage("§aOutfit equipped!");close(s.p);}else s.p.sendMessage("§cCould not save the outfit.");});button(s,-.30,-1.18,"CANCEL",WHITE,0xff26364d,()->close(s.p));
        Cosmetic selected=s.pending.get(s.category);int count=0;for(Slot slot:Slot.values())if(s.pending.get(slot)!=null)count++;
        String selectedName=selected==null?"None":selected.title;if(selectedName.length()>18)selectedName=selectedName.substring(0,17)+"…";
        s.status.text(Component.text(s.category.name()+": "+selectedName+"  ·  "+count+"/4",TextColor.color(GOLD)));
    }
    private void moveCursor(Session s){if(s.cursor!=null&&s.cursor.isValid())s.cursor.teleport(s.at(s.cursorX*.925,s.cursorY*.925-.045,3.70));}
    private Location anchor(Location feet,double eyeHeight,float yaw,float pitch,Cosmetic c,double modelScale){
        double r=Math.toRadians(yaw);Location l=feet.clone();l.setYaw(yaw+c.yaw);l.setPitch(c.slot==Slot.HEAD?pitch:0);
        return l.add(new Vector((-Math.cos(r)*c.x-Math.sin(r)*c.z)*modelScale,eyeHeight+c.y*modelScale,(-Math.sin(r)*c.x+Math.cos(r)*c.z)*modelScale));
    }
    private ItemDisplay accessory(Location at,Cosmetic c,Session s){java.util.function.Consumer<ItemDisplay> init=e->{base(e);e.setVisibleByDefault(false);e.setBillboard(Display.Billboard.FIXED);e.setViewRange(1.5f);e.setTeleportDuration(1);e.setItemDisplayTransform(c.transform);e.setItemStack(icon(c));var t=e.getTransformation();float v=(float)(c.scale*(s==null?1:s.modelScale));t.getScale().set(v,v,v);e.setTransformation(t);};return s==null?at.getWorld().spawn(at,ItemDisplay.class,init):priv(s,at,ItemDisplay.class,init);}
    private Location previewAnchor(Session s,Cosmetic c){return anchor(s.model.getLocation(),1.62*s.modelScale,s.yaw,0,c,s.modelScale);}
    private void updatePreview(Session s){for(ItemDisplay e:s.previews.values()){e.remove();s.all.remove(e);}s.previews.clear();for(Slot slot:Slot.values()){Cosmetic c=HeadEquipment.displayCosmetic(s.pending.get(slot));if(c!=null)s.previews.put(slot,accessory(previewAnchor(s,c),c,s));}HeadEquipment.preview(s);}
    private void rotate(Session s,float delta){s.yaw=(s.yaw+delta)%360;s.model.setRotation(s.yaw,0);s.model.setBodyYaw(s.yaw);for(var entry:s.previews.entrySet())entry.getValue().teleport(previewAnchor(s,s.pending.get(entry.getKey())));}
    private void click(Session s){if(!s.cameraActive)return;sampleMouse(s);if(s.age<10||s.age-s.lastClick<5)return;s.lastClick=s.age;double x=s.cursorX,y=s.cursorY;Hit best=null;double score=Double.MAX_VALUE;for(Hit h:s.hits){double dx=Math.abs(x-h.x),dy=Math.abs(y-h.y);if(dx<=h.w&&dy<=h.h){double v=dx*dx+dy*dy;if(v<score){best=h;score=v;}}}if(best!=null)try{best.action.run();}catch(Exception|LinkageError e){getLogger().log(Level.WARNING,"Wardrobe selection failed",e);s.p.sendMessage("§cWardrobe selection failed. Check the server console.");}}
    private static double clamp(double value,double min,double max){return Math.max(min,Math.min(max,value));}
    // 26.3 uses Mojang-named NMS. No server-side game mode changes are made.
    private static Object handle(Entity e) throws ReflectiveOperationException {return e.getClass().getMethod("getHandle").invoke(e);}
    private static void sendPacket(Player p,Object packet) throws ReflectiveOperationException {
        Object h=handle(p);Object connection=h.getClass().getField("connection").get(h);
        Class<?> packetClass=Class.forName("net.minecraft.network.protocol.Packet");
        connection.getClass().getMethod("send",packetClass).invoke(connection,packet);
    }
    private static void cameraPacket(Player p,Entity target) throws ReflectiveOperationException {
        Class<?> entity=Class.forName("net.minecraft.world.entity.Entity");
        Class<?> packet=Class.forName("net.minecraft.network.protocol.game.ClientboundSetCameraPacket");
        sendPacket(p,packet.getConstructor(entity).newInstance(handle(target)));
    }
    private static void rotationPacket(Player p,float yaw,float pitch) throws ReflectiveOperationException {
        Class<?> packet=Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket");
        sendPacket(p,packet.getConstructor(float.class,boolean.class,float.class,boolean.class).newInstance(yaw,false,pitch,false));
    }
    private void sampleMouse(Session s){
        if(!s.cameraActive)return;
        Location view=s.p.getLocation();float currentYaw=view.getYaw(),currentPitch=view.getPitch();
        double dx=Math.IEEEremainder(currentYaw-s.lastMouseYaw,360),dy=currentPitch-s.lastMousePitch;
        s.lastMouseYaw=currentYaw;s.lastMousePitch=currentPitch;
        // Ignore the acknowledgement of a pitch recenter. The actual camera never moves.
        if(s.rotationReset){if(Math.abs(currentPitch)<5){s.rotationReset=false;}dy=0;}
        double sensitivity=clamp(getConfig().getDouble("camera.pointer-speed",.055),.01,.20);
        if(Math.abs(dx)+Math.abs(dy)>.001){
            s.cursorX=clamp(s.cursorX+dx*sensitivity,-1.65,1.65);
            s.cursorY=clamp(s.cursorY-dy*sensitivity,-1.35,1.03);
            moveCursor(s);
        }
        if(Math.abs(currentPitch)>70&&!s.rotationReset)try{rotationPacket(s.p,currentYaw,0);s.rotationReset=true;}catch(ReflectiveOperationException e){if(!s.inputWarning){s.inputWarning=true;getLogger().log(Level.WARNING,"Pointer pitch reset failed",e);}}
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void move(PlayerMoveEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId());if(s==null||e instanceof PlayerTeleportEvent||e.getTo()==null)return;
        // Do not cancel look packets: the hidden seated player supplies mouse input.
        // No player-position correction is needed while the seat holds the player.
        if(s.seat==null||!s.p.isInsideVehicle())e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void scroll(PlayerItemHeldEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    private void end(Session s,String reason){
        close(s.p);
        if(s.p.isOnline()&&!s.p.isDead())s.p.sendMessage("§7Wardrobe closed: "+reason);
        getLogger().info("Wardrobe closed for "+s.p.getName()+" after "+s.age+" ticks: "+reason);
    }
    private void sessionTick(Session s){
        s.age++;
        if(!s.p.isOnline()||s.p.isDead()){close(s.p);return;}
        if(!Objects.equals(s.p.getWorld(),s.origin.getWorld())){end(s,"world changed");return;}
        if(s.p.getGameMode()==GameMode.SPECTATOR){end(s,"player state changed");return;}
        if(s.age>5&&(s.seat==null||!s.seat.isValid()||!s.seat.equals(s.p.getVehicle()))){end(s,"left wardrobe seat");return;}
        if(s.age>40&&!s.cameraActive){end(s,"camera entity not tracked");return;}
        if(s.age>=5&&!s.cameraActive&&s.rig.isTrackedBy(s.p)){
            try{cameraPacket(s.p,s.rig);s.cameraActive=true;Location v=s.p.getLocation();s.lastMouseYaw=v.getYaw();s.lastMousePitch=v.getPitch();}
            catch(ReflectiveOperationException|LinkageError e){getLogger().log(Level.WARNING,"Wardrobe camera packet failed",e);end(s,"camera setup failed; check console");return;}
        }
        if(s.age==12&&s.cameraActive)try{cameraPacket(s.p,s.rig);}catch(ReflectiveOperationException e){getLogger().log(Level.WARNING,"Wardrobe camera refresh failed",e);end(s,"camera refresh failed");return;}
        sampleMouse(s);
        if(s.age>20*180){end(s,"session timed out");return;}
        // Ground flags and tiny position corrections are not reliable immediately after opening.
        // Do not re-run the opening eligibility check on every tick.
        if(s.age>20){
            if(s.rig==null||!s.rig.isValid()){end(s,"camera removed");return;}
            s.driftTicks=s.p.getLocation().distanceSquared(s.origin)>2.25?s.driftTicks+1:0;
            if(s.driftTicks>=10){end(s,"moved away from wardrobe");return;}
            s.invalidTicks=s.model==null||!s.model.isValid()?s.invalidTicks+1:0;
            if(s.invalidTicks>=10){end(s,"character preview was removed");return;}
        }
        // A sneak key held when opening must be released before it can close the wardrobe.
        // An input API failure must not destroy an otherwise usable wardrobe.
        try{
            Input in=s.p.getCurrentInput();
            if(in==null)return;
            boolean sneak=in.isSneak();
            if(!sneak)s.sneakReady=true;
            if(s.age>10&&sneak&&s.sneakReady){end(s,"Shift pressed");return;}
            if(s.age>5&&s.model!=null&&s.model.isValid()&&in.isLeft()!=in.isRight())rotate(s,in.isLeft()?-4:4);
        }catch(Exception|LinkageError e){if(!s.inputWarning){s.inputWarning=true;getLogger().log(Level.WARNING,"Wardrobe input/rotation failed; click controls remain available",e);s.p.sendMessage("§eWardrobe rotation unavailable. You can still select cosmetics and use Equip or Cancel.");}}
    }
    private void tick(){ticks++;if(ticks%20==0)bedrockCache.clear();for(Session s:new ArrayList<>(sessions.values()))try{sessionTick(s);}catch(Exception|LinkageError e){getLogger().log(Level.WARNING,"Wardrobe session ended unexpectedly",e);end(s,"internal error ("+e.getClass().getSimpleName()+")");}
        for(Player p:Bukkit.getOnlinePlayers())try{Outfit outfit=permitted(p,outfits.getOrDefault(p.getUniqueId(),EMPTY));Worn w=worn.get(p.getUniqueId());if(p.isDead()||p.getGameMode()==GameMode.SPECTATOR||p.isInvisible()||p.isSwimming()||p.isGliding()||outfit.equals(EMPTY)||bedrock(p)){if(w!=null){removeWorn(w);worn.remove(p.getUniqueId());}continue;}if(w==null){w=new Worn();worn.put(p.getUniqueId(),w);}if(!w.current.equals(outfit)){removeWorn(w);w.current=outfit;}
            Location feet=p.getLocation();double eye=p.getEyeLocation().getY()-feet.getY();float yaw=feet.getYaw();for(Slot slot:Slot.values()){Cosmetic c=HeadEquipment.displayCosmetic(outfit.get(slot));if(c!=null){boolean head=slot==Slot.HEAD;w.displays.put(slot,follow(w.displays.get(slot),anchor(feet,eye,head?yaw:p.getBodyYaw(),head?feet.getPitch():0,c,1),c));}}syncVisibility(p,w);
        }catch(Exception|LinkageError e){Worn w=worn.remove(p.getUniqueId());if(w!=null)removeWorn(w);getLogger().log(Level.WARNING,"Cosmetic display failed",e);}HeadEquipment.tick(this);}
    private void syncVisibility(Player owner,Worn w){for(Player viewer:Bukkit.getOnlinePlayers()){boolean visible=viewer.getWorld().equals(owner.getWorld())&&viewer.getLocation().distanceSquared(owner.getLocation())<48*48&&viewer.canSee(owner)&&!bedrock(viewer)&&!(viewer.getUniqueId().equals(owner.getUniqueId())&&sessions.containsKey(owner.getUniqueId()));visible=HeadEquipment.ownVisibility(visible,owner,viewer);UUID id=viewer.getUniqueId();if(visible){if(w.viewers.add(id)||ticks%20==0){for(ItemDisplay e:w.displays.values())viewer.showEntity(this,e);}}else if(w.viewers.remove(id)){for(ItemDisplay e:w.displays.values())viewer.hideEntity(this,e);}}}
    private ItemDisplay follow(ItemDisplay e,Location l,Cosmetic c){if(e==null||!e.isValid()||!Objects.equals(e.getWorld(),l.getWorld())){if(e!=null)e.remove();return accessory(l,c,null);}if(!e.getLocation().equals(l))e.teleport(l);return e;}
    private void removeWorn(Worn w){for(ItemDisplay e:w.displays.values())e.remove();w.displays.clear();w.viewers.clear();}
    private void close(Player p){Session s=sessions.remove(p.getUniqueId());if(s==null)return;
        if(p.isOnline()&&s.cameraActive)try{cameraPacket(p,p);}catch(Exception|LinkageError e){getLogger().log(Level.WARNING,"Failed to restore wardrobe camera",e);}
        if(s.seat!=null&&s.seat.equals(p.getVehicle()))try{p.leaveVehicle();}catch(Exception|LinkageError ignored){}
        if(p.isOnline()&&!p.isDead()&&s.returnView!=null)try{rotationPacket(p,s.returnView.getYaw(),s.returnView.getPitch());}catch(Exception|LinkageError ignored){}
        for(var e:s.locks.entrySet())try{e.getKey().removeModifier(e.getValue());}catch(Exception|LinkageError ignored){}for(Entity e:s.all)try{e.remove();}catch(Exception ignored){} if(s.model!=null)mannequins.remove(s.model.getUniqueId()); }
    @EventHandler(priority=EventPriority.HIGHEST) public void swing(PlayerAnimationEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null){e.setCancelled(true);click(s);}}
    @EventHandler(priority=EventPriority.HIGHEST) public void interact(PlayerInteractEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null){e.setCancelled(true);if(e.getAction()!=org.bukkit.event.block.Action.PHYSICAL)click(s);}}
    @EventHandler(priority=EventPriority.HIGHEST) public void interactEntity(PlayerInteractEntityEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null){e.setCancelled(true);click(s);}else if(mannequins.contains(e.getRightClicked().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST) public void attack(EntityDamageByEntityEvent e){if(e.getDamager() instanceof Player p&&sessions.containsKey(p.getUniqueId())){e.setCancelled(true);click(sessions.get(p.getUniqueId()));}if(mannequins.contains(e.getEntity().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void damage(EntityDamageEvent e){if(e.getEntity() instanceof Player p){Session s=sessions.get(p.getUniqueId());if(s!=null)end(s,"damage received");}}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void teleport(PlayerTeleportEvent e){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null){Location from=e.getFrom(),to=e.getTo();if(to==null||!Objects.equals(from.getWorld(),to.getWorld())||from.distanceSquared(to)>1.0)end(s,"teleported");}if(s==null){Worn w=worn.remove(e.getPlayer().getUniqueId());if(w!=null)removeWorn(w);}}
    @EventHandler public void quit(PlayerQuitEvent e){close(e.getPlayer());Worn w=worn.remove(e.getPlayer().getUniqueId());if(w!=null)removeWorn(w);}
    @EventHandler public void mannequinDeath(EntityDeathEvent e){if(mannequins.contains(e.getEntity().getUniqueId())){e.getDrops().clear();e.setDroppedExp(0);}}
    @EventHandler public void death(PlayerDeathEvent e){close(e.getEntity());Worn w=worn.remove(e.getEntity().getUniqueId());if(w!=null)removeWorn(w);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void inventory(InventoryOpenEvent e){if(e.getPlayer() instanceof Player p){Session s=sessions.get(p.getUniqueId());if(s!=null)end(s,"another inventory opened");}}
    @EventHandler public void drop(PlayerDropItemEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void swap(PlayerSwapHandItemsEvent e){if(sessions.containsKey(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void command(PlayerCommandPreprocessEvent e){String cmd=e.getMessage().split(" ")[0].toLowerCase(Locale.ROOT);if(!cmd.equals("/cosmetics")&&!cmd.equals("/ccosmetics")&&!cmd.endsWith(":cosmetics")&&!cmd.endsWith(":ccosmetics")){Session s=sessions.get(e.getPlayer().getUniqueId());if(s!=null)end(s,"another command used");}}
    private void loadOutfits(){File f=new File(getDataFolder(),"outfits.properties");if(!f.isFile())return;Properties props=new Properties();try(InputStream in=new FileInputStream(f)){props.load(in);for(String k:props.stringPropertyNames())try{String[] parts=props.getProperty(k).split(",",-1);Outfit o=decode(parts);outfits.put(UUID.fromString(k),o);}catch(RuntimeException ignored){}}catch(IOException e){getLogger().log(Level.WARNING,"Unable to load saved outfits",e);}}
    // Legacy saves contain HEAD,BACK; BACK is now the CHEST category. New saves add LEGS and FEET.
    private Outfit decode(String[] parts){Outfit o=EMPTY;for(Slot slot:Slot.values()){int i=slot.ordinal();if(i>=parts.length)continue;Cosmetic c=parse(parts[i]);if(c!=null&&c.slot==slot)o=o.with(slot,c);}return o;}
    private static String encode(Outfit o){StringJoiner ids=new StringJoiner(",");for(Slot slot:Slot.values()){Cosmetic c=o.get(slot);ids.add(c==null?"":c.id);}return ids.toString();}
    private Cosmetic parse(String s){return s.isEmpty()?null:catalog.get(s.toLowerCase(Locale.ROOT));}
    private boolean save(Player p,Outfit o){Properties props=new Properties();try{java.nio.file.Files.createDirectories(getDataFolder().toPath());var target=getDataFolder().toPath().resolve("outfits.properties");var temp=getDataFolder().toPath().resolve("outfits.tmp");if(java.nio.file.Files.isRegularFile(target))try(InputStream in=java.nio.file.Files.newInputStream(target)){props.load(in);}String key=p.getUniqueId().toString();if(o.equals(EMPTY))props.remove(key);else props.setProperty(key,encode(o));try(OutputStream out=java.nio.file.Files.newOutputStream(temp)){props.store(out,"Convergence cosmetic outfits");}try{java.nio.file.Files.move(temp,target,java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING);}catch(java.nio.file.AtomicMoveNotSupportedException ex){java.nio.file.Files.move(temp,target,java.nio.file.StandardCopyOption.REPLACE_EXISTING);}if(o.equals(EMPTY))outfits.remove(p.getUniqueId());else outfits.put(p.getUniqueId(),o);return true;}catch(IOException e){getLogger().log(Level.WARNING,"Unable to save outfit",e);return false;}}
}
