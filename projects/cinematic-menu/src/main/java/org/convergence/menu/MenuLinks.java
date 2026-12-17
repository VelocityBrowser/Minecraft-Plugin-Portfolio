package org.convergence.menu;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Link actions use native dialogs without releasing the Java camera. */
final class MenuLinks {
    private static final String STORE = "https://example.com/store";
    private static final String DISCORD = "https://example.com/community";
    private record Link(String title, String url) {}
    private static Link resolve(String command) {
        String raw=command.trim();
        if(raw.startsWith("/"))raw=raw.substring(1);
        String action=raw.toLowerCase(Locale.ROOT);
        if(action.equals("store"))return new Link("Server Store",STORE);
        if(action.equals("discord"))return new Link("Discord",DISCORD);
        if(action.startsWith("link:"))return new Link("External link",raw.substring(5).trim());
        return null;
    }
    private static String safeUrl(String url) {
        URI uri=URI.create(url);
        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null)throw new IllegalArgumentException("Expected an HTTPS URL");
        return uri.toASCIIString();
    }
    private static final java.util.logging.Logger LOG=java.util.logging.Logger.getLogger("ConvergenceMenu");
    private static Object call(Class<?> owner,String name,Object receiver,Class<?>[] types,Object... args) throws ReflectiveOperationException {
        return owner.getMethod(name,types).invoke(receiver,args);
    }
    // Resolve the documented Paper/Adventure API at runtime; no Brigadier command parsing.
    private static void showNative(Player player,Link link,String url) throws ReflectiveOperationException {
        Class<?> component=Class.forName("net.kyori.adventure.text.Component");
        Class<?> click=Class.forName("net.kyori.adventure.text.event.ClickEvent");
        String root="io.papermc.paper.registry.data.dialog.";
        Class<?> body=Class.forName(root+"body.DialogBody");
        Class<?> base=Class.forName(root+"DialogBase");
        Class<?> after=Class.forName(root+"DialogBase$DialogAfterAction");
        Class<?> action=Class.forName(root+"action.DialogAction");
        Class<?> button=Class.forName(root+"ActionButton");
        Class<?> type=Class.forName(root+"type.DialogType");
        Class<?> dialog=Class.forName("io.papermc.paper.dialog.Dialog");
        Class<?> factory=Class.forName("io.papermc.paper.registry.RegistryBuilderFactory");
        Class<?> builder=Class.forName(root+"DialogRegistryEntry$Builder");
        Class<?> audience=Class.forName("net.kyori.adventure.audience.Audience");
        Class<?> dialogLike=Class.forName("net.kyori.adventure.dialog.DialogLike");
        java.lang.reflect.Method text=component.getMethod("text",String.class);
        java.lang.reflect.Method plain=body.getMethod("plainMessage",component,int.class);
        Object title=text.invoke(null,link.title());
        List<Object> messages=List.of(plain.invoke(null,text.invoke(null,"Are you sure you want to open this website?"),320),
            plain.invoke(null,text.invoke(null,url),320),
            plain.invoke(null,text.invoke(null,"Only open links from websites you trust."),320));
        Object dialogBase=call(base,"create",null,new Class<?>[]{component,component,boolean.class,boolean.class,after,List.class,List.class},title,null,true,false,after.getField("CLOSE").get(null),messages,List.of());
        Object open=call(action,"staticAction",null,new Class<?>[]{click},call(click,"openUrl",null,new Class<?>[]{String.class},url));
        Object copy=call(action,"staticAction",null,new Class<?>[]{click},call(click,"copyToClipboard",null,new Class<?>[]{String.class},url));
        java.lang.reflect.Method createButton=button.getMethod("create",component,component,int.class,action);
        Object yes=createButton.invoke(null,text.invoke(null,"Open"),null,100,open);
        Object clipboard=createButton.invoke(null,text.invoke(null,"Copy Link"),null,100,copy);
        Object back=createButton.invoke(null,text.invoke(null,"Back"),null,100,null);
        Object exit=createButton.invoke(null,text.invoke(null,"Return to menu"),null,150,null);
        Object dialogType=call(type,"multiAction",null,new Class<?>[]{List.class,button,int.class},List.of(yes,clipboard,back),exit,3);
        java.util.function.Consumer<Object> configure=f->{
            try {
                Object b=call(factory,"empty",f,new Class<?>[0]);
                call(builder,"base",b,new Class<?>[]{base},dialogBase);
                call(builder,"type",b,new Class<?>[]{type},dialogType);
            } catch(ReflectiveOperationException e){throw new IllegalStateException("Could not configure Paper dialog",e);}
        };
        Object nativeDialog=call(dialog,"create",null,new Class<?>[]{java.util.function.Consumer.class},configure);
        call(audience,"showDialog",player,new Class<?>[]{dialogLike},nativeDialog);
    }
    /** True means the action was consumed, even if the dialog failed. */
    static boolean openJava(Player player,String command) {
        Link link=resolve(command);
        if(link==null)return false;
        try {
            showNative(player,link,safeUrl(link.url()));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){
            LOG.log(java.util.logging.Level.WARNING,"Native link dialog failed for "+link.title()+" (menu remains open)",ex);
            player.sendMessage("§cCould not open the native link dialog. See server console for the exact error.");
        }
        return true;
    }
    /** Existing non-link commands still run as the selecting player. */
    static boolean execute(Player player,String command) {
        Link link=resolve(command);
        if(link==null)return player.performCommand(command);
        String url;
        try {url=safeUrl(link.url());}catch(IllegalArgumentException ex){player.sendMessage("§cThis menu link is invalid.");return false;}
        try {
            BedrockForms.Endpoint ep=BedrockForms.detect(player.getUniqueId());
            if(ep==null)return openJava(player,command);
            JavaPlugin plugin=JavaPlugin.getProvidingPlugin(MenuLinks.class);
            AtomicBoolean responded=new AtomicBoolean();
            Runnable back=()->{
                if(!responded.compareAndSet(false,true))return;
                try{Bukkit.getScheduler().runTask(plugin,()->{if(player.isOnline())player.performCommand("cmenu");});}
                catch(RuntimeException ignored){}
            };
            boolean sent=ep.send(player.getUniqueId(),"§b"+link.title(),"§f"+url+"\n\n§7Open this address in your browser. Bedrock does not support automatic external link opening here.",List.of("Back to menu"),List.of(""),index->back.run(),back);
            if(sent)return true;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){/* retain the old Bedrock chat fallback if the form cannot be sent */}
        player.sendMessage("§b"+link.title()+": §f"+url);return true;
    }
}
