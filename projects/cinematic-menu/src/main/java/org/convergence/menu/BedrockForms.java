package org.convergence.menu;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

/** Optional runtime bridge: do not bundle or shadow Geyser/Floodgate/Cumulus. */
final class BedrockForms {
    private static final String GEYSER="org.geysermc.geyser.api.GeyserApi";
    private static final String FLOODGATE="org.geysermc.floodgate.api.FloodgateApi";
    record Endpoint(Class<?> api, Object instance, String name) {
        boolean send(UUID uuid, String title, String content, List<String> labels,
                     List<String> icons, IntConsumer selected, Runnable closed) throws ReflectiveOperationException {
            // Use the provider's own class loader, including its copy of Cumulus.
            ClassLoader loader=api.getClassLoader();
            Class<?> form=Class.forName("org.geysermc.cumulus.form.Form",true,loader);
            Class<?> simple=Class.forName("org.geysermc.cumulus.form.SimpleForm",true,loader);
            Class<?> builderType=Class.forName("org.geysermc.cumulus.form.SimpleForm$Builder",true,loader);
            Class<?> response=Class.forName("org.geysermc.cumulus.response.SimpleFormResponse",true,loader);
            Method clicked=response.getMethod("clickedButtonId");
            Object builder=simple.getMethod("builder").invoke(null);
            builderType.getMethod("title",String.class).invoke(builder,title);
            builderType.getMethod("content",String.class).invoke(builder,content);
            for(int i=0;i<labels.size();i++) {
                String icon=icons.get(i);
                if(icon.isEmpty())builderType.getMethod("button",String.class).invoke(builder,labels.get(i));
                else {
                    Class<?> type=Class.forName("org.geysermc.cumulus.util.FormImage$Type",true,loader);
                    Object path=type.getField("PATH").get(null);
                    builderType.getMethod("button",String.class,type,String.class).invoke(builder,labels.get(i),path,icon);
                }
            }
            Consumer<Object> handler=result->{
                int index;
                try {index=((Number)clicked.invoke(result)).intValue();}
                catch(ReflectiveOperationException|RuntimeException ex){closed.run();return;}
                selected.accept(index);
            };
            builderType.getMethod("validResultHandler",Consumer.class).invoke(builder,handler);
            builderType.getMethod("closedOrInvalidResultHandler",Runnable.class).invoke(builder,closed);
            Object built=builderType.getMethod("build").invoke(builder);
            return Boolean.TRUE.equals(api.getMethod("sendForm",UUID.class,form).invoke(instance,uuid,built));
        }
    }
    static Endpoint detect(UUID uuid) throws ReflectiveOperationException {
        ReflectiveOperationException failure=null;
        for(String name:List.of(GEYSER,FLOODGATE)) {
            Class<?> api;
            try {api=Class.forName(name);}
            catch(ClassNotFoundException absent){continue;}
            boolean geyser=name.equals(GEYSER);
            try {
                Object instance=api.getMethod(geyser?"api":"getInstance").invoke(null);
                if(instance==null)throw new IllegalStateException("API is not initialized: "+name);
                if(Boolean.TRUE.equals(api.getMethod(geyser?"isBedrockPlayer":"isFloodgatePlayer",UUID.class).invoke(instance,uuid)))
                    return new Endpoint(api,instance,geyser?"Geyser":"Floodgate");
            } catch(ReflectiveOperationException ex){failure=ex;}
        }
        if(failure!=null)throw failure;
        return null;
    }
}
