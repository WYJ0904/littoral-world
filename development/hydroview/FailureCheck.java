package tempest;

import java.lang.reflect.Modifier;
import java.util.concurrent.*;

/** Separate offline JVM. Inject the render fault latch but never create a Minecraft client. */
public final class FailureCheck {
    public static void main(String[] args)throws Exception{
        var fault=WeatherView.class.getDeclaredMethod("gpuFailure",boolean.class,RuntimeException.class);
        fault.setAccessible(true);
        var state=WeatherView.class.getDeclaredField("storm");
        state.setAccessible(true);
        var flag=WeatherView.class.getDeclaredField("hydroFailed");
        if(!Modifier.isVolatile(flag.getModifiers())||!WeatherView.hydroAvailable())throw new AssertionError();
        var s=new Storm(4,21,200,80,0,64,0,96,8,1,.1f,Wind.DEFAULT,
                        new Basin(0,64,0,Basin.Source.RAIN),false,-1);
        state.set(null,s);
        fault.invoke(null,false,new IllegalStateException("Expected offline weather failure"));
        if(!WeatherView.hydroAvailable()||WeatherView.localStorm()!=s)throw new AssertionError();
        var ready=new CountDownLatch(1);
        try(var executor=Executors.newSingleThreadExecutor()){
            var read=executor.submit(()->{
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                ready.countDown();
                while(WeatherView.hydroAvailable()&&System.nanoTime()<until)Thread.onSpinWait();
                return !WeatherView.hydroAvailable()&&WeatherView.localStorm()==null;
            });
            if(!ready.await(3,TimeUnit.SECONDS))throw new AssertionError();
            fault.invoke(null,true,new IllegalStateException("Expected offline flood failure"));
            if(!read.get(4,TimeUnit.SECONDS))throw new AssertionError();
        }
        WeatherView.release();
        var nonFlood=new Storm(2,21,200,80,0,64,0,96,0,1,.1f,Wind.DEFAULT,null,false,-1);
        state.set(null,nonFlood);
        if(WeatherView.hydroAvailable()||WeatherView.localStorm()!=nonFlood)throw new AssertionError();
        System.out.println("PASS weather-only failure retains water, cross-thread hydro failure hides local hazard, latch survives release, non-flood storm still accepted");
    }
}
