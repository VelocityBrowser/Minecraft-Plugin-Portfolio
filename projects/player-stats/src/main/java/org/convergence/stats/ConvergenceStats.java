package org.convergence.stats;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;
import java.util.function.ToDoubleFunction;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import net.milkbowl.vault.economy.Economy;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

public final class ConvergenceStats extends JavaPlugin implements Listener {
    private static final String P = "§x§7§C§A§9§F§F", H = "§x§D§B§E§9§F§F", D = "§x§7§8§9§6§C§8", G = "§7", W = "§f";
    private static final String PREFIX = P + "§l✦ " + H + "Convergence " + G + "» ";
    private static final int[] RESULT_SLOTS = {19,20,21,22,23,24,25,28,29,30};
    private final Map<UUID, Snapshot> cache = new HashMap<>();
    private final EnumMap<Category,List<Snapshot>> rankings = new EnumMap<>(Category.class);
    private final ArrayDeque<OfflinePlayer> pending = new ArrayDeque<>();
    private Economy economy;
    private boolean scanning, ready;
    private long lastCompleted;
    private Set<String> excluded;
    private record Snapshot(UUID id, String name, double balance, int kills, int deaths, int mobs, long ticks) {}
    private enum Category {
        MONEY("Wealth", Material.GOLD_INGOT, Snapshot::balance),
        KILLS("Player kills", Material.DIAMOND_SWORD, Snapshot::kills),
        DEATHS("Deaths", Material.SKELETON_SKULL, Snapshot::deaths),
        TIME("Playtime", Material.CLOCK, Snapshot::ticks),
        MOBS("Mob kills", Material.ZOMBIE_HEAD, Snapshot::mobs);
        final String label; final Material icon; final ToDoubleFunction<Snapshot> value;
        Category(String label, Material icon, ToDoubleFunction<Snapshot> value) {this.label=label;this.icon=icon;this.value=value;}
    }
    private static final class Menu implements InventoryHolder {
        final Category category; Inventory inventory;
        Menu(Category category) { this.category=category; }
        @Override public Inventory getInventory() {return inventory;}
    }
    @Override public void onEnable() {
        saveDefaultConfig();
        excluded = new HashSet<>();
        for(String name:getConfig().getStringList("leaderboards.excluded-names")) excluded.add(name.toLowerCase(Locale.ROOT));
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskLater(this, this::beginScan, 20L);
        long interval = Math.max(30, getConfig().getInt("leaderboards.refresh-seconds",300))*20L;
        Bukkit.getScheduler().runTaskTimer(this,this::beginScan,interval,interval);
        Bukkit.getScheduler().runTaskTimer(this,this::scanBatch,2L,2L);
        getLogger().info("Convergence dashboard (Paper 26.3 target) enabled. Economy is read-only through Vault. Custom dashboard background available.");
    }
    @Override public void onDisable() {
        for(Player p:Bukkit.getOnlinePlayers()) if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu) p.closeInventory();
    }
    private Economy provider() {
        economy = Bukkit.getServicesManager().load(Economy.class);
        return economy;
    }
    private double balance(OfflinePlayer p, Economy e) {
        if(e==null) return Double.NaN;
        try { if(!e.hasAccount(p)) return Double.NaN; double n=e.getBalance(p); return Double.isFinite(n)?n:Double.NaN; }
        catch(RuntimeException ex) {return Double.NaN;}
    }
    private int stat(OfflinePlayer p, Statistic s) {
        try {return Math.max(0,p.getStatistic(s));} catch(RuntimeException ex) {return -1;}
    }
    private Snapshot snapshot(OfflinePlayer p, Economy e) {
        return new Snapshot(p.getUniqueId(),p.getName(),balance(p,e),stat(p,Statistic.PLAYER_KILLS),stat(p,Statistic.DEATHS),stat(p,Statistic.MOB_KILLS),stat(p,Statistic.PLAY_ONE_MINUTE));
    }
    private void beginScan() {
        if(scanning) return;
        pending.clear(); cache.clear();
        Map<UUID,OfflinePlayer> players = new LinkedHashMap<>();
        if(getConfig().getBoolean("leaderboards.include-offline",true)) for(OfflinePlayer p:Bukkit.getOfflinePlayers()) players.put(p.getUniqueId(),p);
        for(Player p:Bukkit.getOnlinePlayers()) players.put(p.getUniqueId(),p);
        for(OfflinePlayer p:players.values()) if(p.getName()!=null && !excluded.contains(p.getName().toLowerCase(Locale.ROOT))) pending.add(p);
        scanning=true;
    }
    private void scanBatch() {
        if(!scanning) return;
        Economy e=provider();
        int limit=Math.max(1,Math.min(20,getConfig().getInt("leaderboards.players-per-tick",2)));
        for(int i=0;i<limit && !pending.isEmpty();i++) {OfflinePlayer p=pending.remove(); Snapshot s=snapshot(p,e); cache.put(s.id,s);}
        if(!pending.isEmpty()) return;
        for(Category c:Category.values()) {
            List<Snapshot> list = new ArrayList<>();
            for(Snapshot s:cache.values()) {double value=c.value.applyAsDouble(s); if(Double.isFinite(value) && (c==Category.MONEY || value>=0)) list.add(s);}
            list.sort(Comparator.<Snapshot>comparingDouble(c.value).reversed().thenComparing(Snapshot::name,String.CASE_INSENSITIVE_ORDER).thenComparing(Snapshot::id));
            rankings.put(c,List.copyOf(list));
        }
        scanning=false; ready=true; lastCompleted=System.currentTimeMillis();
    }
    @Override public boolean onCommand(CommandSender sender,Command cmd,String label,String[] args) {
        if(!(sender instanceof Player p)) {sender.sendMessage("This menu can only be opened in game.");return true;}
        if(!p.hasPermission("convergence.stats.use")) {p.sendMessage(PREFIX+"You don't have permission.");return true;}
        if(cmd.getName().equalsIgnoreCase("ctop") || (args.length>0 && args[0].equalsIgnoreCase("top"))) open(p,Category.MONEY); else open(p,null);
        return true;
    }
    private static String num(double n) {return new DecimalFormat("#,##0.##",DecimalFormatSymbols.getInstance(Locale.US)).format(n);}
    private String money(double n) {
        if(!Double.isFinite(n)) return G+"Unavailable";
        try {if(economy!=null) return economy.format(n);}catch(RuntimeException ignored){}
        return "$"+num(n);
    }
    private static String count(int i) {return i<0?"Unavailable":num(i);}
    private static String duration(long ticks) {
        if(ticks<0) return "Unavailable";
        long m=ticks/1200, d=m/1440, h=(m/60)%24;
        return (d>0?d+"d ":"")+(h>0||d>0?h+"h ":"")+(m%60)+"m";
    }
    private static String ratio(Snapshot s) {return s.kills<0||s.deaths<0?"Unavailable":num((double)s.kills/Math.max(1,s.deaths));}
    private String display(Category c, Snapshot s) {return switch(c){case MONEY -> money(s.balance); case TIME -> duration(s.ticks); default -> count((int)c.value.applyAsDouble(s));};}
    private static ItemStack item(Material mat,String name,String... lore) {
        ItemStack item=new ItemStack(mat); ItemMeta meta=item.getItemMeta();
        if(meta!=null) {meta.setDisplayName(name);meta.setLore(Arrays.asList(lore));meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);item.setItemMeta(meta);} return item;
    }
    private static void put(Inventory inv,int slot,Material mat,String title,String... lore) {inv.setItem(slot,item(mat,title,lore));}
    private static void tile(Inventory inv,int slot,Material mat,String title,String value,String subtitle) {put(inv,slot,mat,H+"§l"+title,"",G+"» "+W+value,"",D+subtitle);}
    private Inventory frame(Menu menu,String title, String heading, boolean background) {
        Inventory inv;
        if(background) {
            // An inventory-local bitmap font draws behind the item layer. No global chest texture override.
            Component art = Component.text("\uE900"+(menu.category==null?"\uE901":"\uE902")+"\uE903",TextColor.color(0xFFFFFF));
            art=art.font(Key.key("convergence_stats:dashboard"));
            Component label=Component.text(heading,TextColor.color(0xDBE9FF));
            label=label.font(Key.key("minecraft:default"));
            Component full=Component.text("");
            full=full.append(art).append(label);
            inv=Bukkit.createInventory(menu,54,full);
        } else inv=Bukkit.createInventory(menu,54,title);
        menu.inventory=inv;
        if(background)return inv;
        ItemStack dark=item(Material.BLACK_STAINED_GLASS_PANE," "); ItemStack purple=item(Material.PURPLE_STAINED_GLASS_PANE," ");
        for(int i=0;i<54;i++) if(i<9||i>=45||i%9==0||i%9==8) inv.setItem(i,(i==0||i==8||i==45||i==53)?purple:dark);
        return inv;
    }
    private void open(Player p,Category category) {
        if(!p.isOnline()||!p.hasPermission("convergence.stats.use")) return;
        Economy e=provider(); Snapshot s=snapshot(p,e);
        boolean bedrock=isBedrock(p);
        if(bedrock && getConfig().getBoolean("appearance.bedrock-forms",true) && openBedrock(p,category,s))return;
        Menu menu=new Menu(category);
        boolean custom = getConfig().getBoolean("appearance.custom-icons",true) && !bedrock;
        boolean background = custom && getConfig().getBoolean("appearance.custom-background",true);
        String heading=category==null?p.getName():"Rankings";
        Inventory inv=frame(menu,P+"§lCONVERGENCE "+G+"| "+H+heading,heading,background);
        if(category==null) {
            inv.setItem(4,head(p,H+"§l"+p.getName(),G+"Your personal statistics",D+"Your journey, your legacy."));
            tile(inv,11,Material.GOLD_INGOT,"Balance",money(s.balance),"Click to view wealth rankings");
            tile(inv,13,Material.DIAMOND_SWORD,"Player kills",count(s.kills),"Click to view kill rankings");
            tile(inv,15,Material.SKELETON_SKULL,"Deaths",count(s.deaths),"Click to view death rankings");
            tile(inv,20,Material.COMPASS,"K/D ratio",ratio(s),"Kills / max(1, deaths)");
            tile(inv,22,Material.CLOCK,"Playtime",duration(s.ticks),"Click to view playtime rankings");
            tile(inv,24,Material.ZOMBIE_HEAD,"Mob kills",count(s.mobs),"Click to view mob rankings");
            tile(inv,29,Material.EXPERIENCE_BOTTLE,"XP level",num(p.getLevel()),"Current vanilla experience level");
            tile(inv,31,Material.AMETHYST_SHARD,"Server",Bukkit.getOnlinePlayers().size()+" / "+2026+" online",p.getWorld().getName()+" • "+p.getPing()+" ms ping");
            tile(inv,33,Material.WRITABLE_BOOK,"Your position",rank(Category.MONEY,p.getUniqueId()),"Click to view wealth leaderboard");
            put(inv,40,Material.GOLDEN_HELMET,P+"§lLEADERBOARDS","",G+"Compare your progress with other players.",H+"Click to browse rankings");
            put(inv,48,Material.SUNFLOWER,H+"Refresh",G+"Update your personal statistics");
        } else {
            put(inv,4,Material.NETHER_STAR,H+"§l"+category.label.toUpperCase(Locale.ROOT)+" RANKINGS",G+"Your position: "+W+rank(category,p.getUniqueId()),D+scanStatus());
            int[] tabs={10,11,13,15,16}; int i=0;
            for(Category c:Category.values()) put(inv,tabs[i++],c.icon,(c==category?P+"§l▶ ":H)+c.label,G+(c==category?"Selected category":"Click to switch"));
            List<Snapshot> list=rankings.getOrDefault(category,List.of());
            if(category==Category.MONEY && e==null) put(inv,22,Material.BARRIER,H+"Economy unavailable",G+"Check Essentials and Vault.");
            else if(list.isEmpty()) put(inv,22,Material.PAPER,H+(ready?"No ranked players":"Preparing rankings"),G+"Refresh the menu in a moment.");
            else for(i=0;i<Math.min(10,list.size());i++) {
                Snapshot entry=list.get(i); Material medal=i==0?Material.GOLD_BLOCK:i==1?Material.IRON_BLOCK:i==2?Material.COPPER_BLOCK:Material.PAPER;
                put(inv,RESULT_SLOTS[i],medal,(i==0?"§6":H)+"§l#"+(i+1)+" "+W+entry.name,"",G+category.label+": "+W+display(category,entry),entry.id.equals(p.getUniqueId())?P+"That's you!":D+"Convergence rankings");
            }
            put(inv,40,category.icon,H+"§lYour "+category.label,G+"Value: "+W+display(category,s),G+"Rank: "+W+rank(category,p.getUniqueId()),D+"Ranks update periodically");
            put(inv,46,Material.ARROW,H+"Back to profile",G+"Return to your dashboard");
            put(inv,48,Material.SUNFLOWER,H+"Refresh view",G+scanStatus());
        }
        put(inv,49,Material.BARRIER,"§cClose",G+"Return to the game");
        if (custom) applyModels(inv,category);
        p.openInventory(inv);
    }
    private static ItemStack head(Player p,String name,String... lore) {
        ItemStack stack=item(Material.PLAYER_HEAD,name,lore);
        if(stack.getItemMeta() instanceof SkullMeta meta) {
            meta.setOwningPlayer(p); stack.setItemMeta(meta);
        }
        return stack;
    }
    private boolean isBedrock(Player p) {
        // Reflection keeps Geyser and Floodgate optional.
        try {
            Class<?> api=Class.forName("org.geysermc.geyser.api.GeyserApi");
            Object instance=api.getMethod("api").invoke(null);
            if(Boolean.TRUE.equals(api.getMethod("isBedrockPlayer",UUID.class).invoke(instance,p.getUniqueId())))return true;
        } catch(ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            Class<?> api=Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Object instance=api.getMethod("getInstance").invoke(null);
            return Boolean.TRUE.equals(api.getMethod("isFloodgatePlayer",UUID.class).invoke(instance,p.getUniqueId()));
        } catch(ReflectiveOperationException | LinkageError | RuntimeException ignored) {return false;}
    }
    // Bedrock-native Cumulus forms. Reflection keeps the API optional on Java-only servers.
    private record FormButton(String label, String icon, Runnable action) {}
    private boolean formWarning;
    private String bedrockAvatar(Player p) {
        if (!getConfig().getBoolean("appearance.bedrock-player-head",true)) return "avatar";
        UUID id=p.getUniqueId();
        // Use the original Floodgate UUID, even for linked Java accounts.
        try {
            Class<?> api=Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Object instance=api.getMethod("getInstance").invoke(null);
            Object player=api.getMethod("getPlayer",UUID.class).invoke(instance,id);
            Class<?> fp=Class.forName("org.geysermc.floodgate.api.player.FloodgatePlayer",true,api.getClassLoader());
            if(player!=null) id=(UUID)fp.getMethod("getJavaUniqueId").invoke(player);
        } catch(ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        // Geyser-only installations may have a Java UUID; use the XUID if available.
        if(id.getMostSignificantBits()!=0L) try {
            Class<?> api=Class.forName("org.geysermc.geyser.api.GeyserApi");
            Object instance=api.getMethod("api").invoke(null);
            Object connection=api.getMethod("connectionByUuid",UUID.class).invoke(instance,p.getUniqueId());
            Class<?> c=Class.forName("org.geysermc.geyser.api.connection.GeyserConnection",true,api.getClassLoader());
            if(connection!=null) id=new UUID(0L,Long.parseUnsignedLong(String.valueOf(c.getMethod("xuid").invoke(connection))));
        } catch(ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        return "https://mc-heads.net/avatar/"+id+"/64.png";
    }
    private static String bedText(String value) { return value.replaceAll("(?i)§x(?:§[0-9a-f]){6}", ""); }
    private boolean sendBedrock(Player p, String title, String content, List<FormButton> buttons) {
        String[][] apis={{"org.geysermc.geyser.api.GeyserApi","api","isBedrockPlayer"},{"org.geysermc.floodgate.api.FloodgateApi","getInstance","isFloodgatePlayer"}};
        Throwable problem=null;
        for(String[] entry:apis) try {
            Class<?> api=Class.forName(entry[0]); Object instance=api.getMethod(entry[1]).invoke(null);
            if(!Boolean.TRUE.equals(api.getMethod(entry[2],UUID.class).invoke(instance,p.getUniqueId())))continue;
            ClassLoader loader=api.getClassLoader();
            Class<?> simple=Class.forName("org.geysermc.cumulus.form.SimpleForm",true,loader);
            Class<?> builder=Class.forName("org.geysermc.cumulus.form.SimpleForm$Builder",true,loader);
            Class<?> form=Class.forName("org.geysermc.cumulus.form.Form",true,loader);
            Class<?> imageType=Class.forName("org.geysermc.cumulus.util.FormImage$Type",true,loader);
            Class<?> response=Class.forName("org.geysermc.cumulus.response.SimpleFormResponse",true,loader);
            Object b=simple.getMethod("builder").invoke(null);
            builder.getMethod("title",String.class).invoke(b,title);
            builder.getMethod("content",String.class).invoke(b,bedText(content));
            boolean images=getConfig().getBoolean("appearance.bedrock-custom-images",true);
            Object path=imageType.getField("PATH").get(null);
            for(FormButton button:buttons) {
                if(images && button.icon()!=null) {
                    boolean remote=button.icon().startsWith("https://mc-heads.net/avatar/");
                    Object type=remote?imageType.getField("URL").get(null):path;
                    String location=remote?button.icon():"textures/convergence_stats/"+button.icon()+".png";
                    builder.getMethod("button",String.class,imageType,String.class).invoke(b,bedText(button.label()),type,location);
                }
                else builder.getMethod("button",String.class).invoke(b,bedText(button.label()));
            }
            java.lang.reflect.Method clicked=response.getMethod("clickedButtonId");
            java.util.function.Consumer<Object> handler=result->{
                try {
                    int index=((Number)clicked.invoke(result)).intValue();
                    if(index>=0 && index<buttons.size()) Bukkit.getScheduler().runTask(this,()->{
                        if(p.isOnline() && p.hasPermission("convergence.stats.use")) buttons.get(index).action().run();
                    });
                } catch(ReflectiveOperationException | RuntimeException ex) {getLogger().warning("Bedrock form response failed: "+ex);}
            };
            builder.getMethod("validResultHandler",java.util.function.Consumer.class).invoke(b,handler);
            Object built=builder.getMethod("build").invoke(b);
            if(Boolean.TRUE.equals(api.getMethod("sendForm",UUID.class,form).invoke(instance,p.getUniqueId())))return true;
        } catch(ReflectiveOperationException | LinkageError | RuntimeException ex) {problem=ex;}
        if(!formWarning) {formWarning=true;getLogger().warning("Bedrock forms unavailable; using standard inventory fallback. "+(problem==null?"No local Geyser/Floodgate form session.":problem));}
        return false;
    }
    private boolean openBedrock(Player p, Category category, Snapshot s) {
        List<FormButton> buttons=new ArrayList<>();
        String title, content;
        if(category==null) {
            title=getConfig().getBoolean("appearance.bedrock-custom-background",true)?"§bCONVERGENCE STATS§r | §f"+p.getName():"§9§lCONVERGENCE §r§8| §b"+p.getName();
            content="§bYour journey, your legacy.\n§7"+p.getWorld().getName()+" | "+p.getPing()+" ms";
            buttons.add(new FormButton("§9§l"+p.getName()+"§r\nYour personal profile",bedrockAvatar(p),()->open(p,null)));
            buttons.add(new FormButton("§9Balance\n§r"+money(s.balance),"wealth",()->open(p,Category.MONEY)));
            buttons.add(new FormButton("§9Player kills\n§r"+count(s.kills),"kills",()->open(p,Category.KILLS)));
            buttons.add(new FormButton("§9Deaths\n§r"+count(s.deaths),"deaths",()->open(p,Category.DEATHS)));
            buttons.add(new FormButton("§9K/D ratio\n§r"+ratio(s),"ratio",()->open(p,null)));
            buttons.add(new FormButton("§9Playtime\n§r"+duration(s.ticks),"time",()->open(p,Category.TIME)));
            buttons.add(new FormButton("§9Mob kills\n§r"+count(s.mobs),"mobs",()->open(p,Category.MOBS)));
            buttons.add(new FormButton("§9XP level\n§r"+num(p.getLevel()),"xp",()->open(p,null)));
            buttons.add(new FormButton("§9Server\n§r"+Bukkit.getOnlinePlayers().size()+" / 2026 online","server",()->open(p,null)));
            buttons.add(new FormButton("§9Wealth rank\n§r"+rank(Category.MONEY,p.getUniqueId()),"rank",()->open(p,Category.MONEY)));
            buttons.add(new FormButton("§9All leaderboards","trophy",()->open(p,Category.MONEY)));
        } else {
            title=getConfig().getBoolean("appearance.bedrock-custom-background",true)?"§bCONVERGENCE STATS§r | §fRankings":"§9§lCONVERGENCE §r§8| §bRankings";
            StringBuilder body=new StringBuilder("§b§l"+category.label.toUpperCase(Locale.ROOT)+"§r\n§bYour rank: §r"+rank(category,p.getUniqueId())+"\n§bYour value: §r"+display(category,s)+"\n§7"+scanStatus()+"\n\n");
            List<Snapshot> list=rankings.getOrDefault(category,List.of());
            if(list.isEmpty())body.append(ready?"No ranked players.":"Preparing rankings...");
            else for(int i=0;i<Math.min(10,list.size());i++) {
                Snapshot entry=list.get(i);
                body.append(i==0?"§6":i==1?"§7":i==2?"§6":"§b").append("#").append(i+1).append(" §r").append(entry.name).append(" — ").append(display(category,entry)).append(entry.id.equals(p.getUniqueId())?" §b(you)":"").append("\n");
            }
            content=body.toString();
            for(Category c:Category.values()) if(c!=category) buttons.add(new FormButton("§9"+c.label,icon(c.icon),()->open(p,c)));
            buttons.add(new FormButton("§9Back to profile","back",()->open(p,null)));
        }
        buttons.add(new FormButton("§9Refresh","refresh",()->open(p,category)));
        buttons.add(new FormButton("§cClose","close",()->{}));
        return sendBedrock(p,title,content,List.copyOf(buttons));
    }

    private static String icon(Material mat) {
        return switch(mat) {
            case GOLD_INGOT -> "wealth"; case DIAMOND_SWORD -> "kills";
            case SKELETON_SKULL -> "deaths"; case ZOMBIE_HEAD -> "mobs";
            case COMPASS -> "ratio"; case CLOCK -> "time";
            case EXPERIENCE_BOTTLE -> "xp"; case AMETHYST_SHARD -> "server";
            case WRITABLE_BOOK -> "rank"; case GOLDEN_HELMET -> "trophy";
            case SUNFLOWER -> "refresh"; case ARROW -> "back";
            case NETHER_STAR -> "trophy"; case PLAYER_HEAD -> "face";
            case BLACK_STAINED_GLASS_PANE -> "frame_dark"; case PURPLE_STAINED_GLASS_PANE -> "frame_purple";
            case GOLD_BLOCK -> "medal_gold"; case IRON_BLOCK -> "medal_silver";
            case COPPER_BLOCK -> "medal_bronze"; default -> null;
        };
    }
    private void applyModels(Inventory inv,Category category) {
        for(int slot=0;slot<54;slot++) {
            ItemStack stack=inv.getItem(slot); if(stack==null)continue;
            String id=icon(stack.getType());
            if(slot==49)id="close";
            if(category!=null && stack.getType()==Material.PAPER) {
                for(int result:RESULT_SLOTS)if(result==slot && (slot!=22 || rankings.getOrDefault(category,List.of()).size()>=4))id="medal_plain";
                // Slot 22 is also the empty-state slot.
            }
            if(id==null)continue;
            ItemMeta meta=stack.getItemMeta();if(meta==null)continue;
            meta.setItemModel(new NamespacedKey("convergence_stats",id));
            stack.setItemMeta(meta);inv.setItem(slot,stack);
        }
    }
    private String rank(Category c,UUID id) {
        if(!ready)return "Calculating...";
        List<Snapshot> list=rankings.getOrDefault(c,List.of());
        for(int i=0;i<list.size();i++) if(list.get(i).id.equals(id))return "#"+(i+1)+" / "+list.size();
        return "Unranked";
    }
    private String scanStatus(){return scanning?"Updating rankings...":!ready?"Preparing rankings...":"Updated "+Math.max(0,(System.currentTimeMillis()-lastCompleted)/1000)+"s ago";}
    @EventHandler public void click(InventoryClickEvent ev) {
        if(!(ev.getView().getTopInventory().getHolder() instanceof Menu m))return;
        ev.setCancelled(true);
        if(!(ev.getWhoClicked() instanceof Player p)||ev.getRawSlot()<0||ev.getRawSlot()>=54)return;
        int slot=ev.getRawSlot(); Category next=m.category; boolean act=true;
        if(slot==49) {Bukkit.getScheduler().runTask(this,()->{if(p.getOpenInventory().getTopInventory().getHolder()==m)p.closeInventory();});return;}
        if(slot==48) {} else if(m.category==null) {
            switch(slot){case 11,33,40 -> next=Category.MONEY;case 13 -> next=Category.KILLS;case 15 -> next=Category.DEATHS;case 22 -> next=Category.TIME;case 24 -> next=Category.MOBS;default -> act=false;}
        } else {switch(slot){case 46 -> next=null;case 10 -> next=Category.MONEY;case 11 -> next=Category.KILLS;case 13 -> next=Category.DEATHS;case 15 -> next=Category.TIME;case 16 -> next=Category.MOBS;default -> act=false;}}
        if(act) {Category target=next;Bukkit.getScheduler().runTask(this,()->{if(p.getOpenInventory().getTopInventory().getHolder()==m)open(p,target);});}
    }
    @EventHandler public void drag(InventoryDragEvent ev) {if(ev.getView().getTopInventory().getHolder() instanceof Menu)ev.setCancelled(true);}
}
