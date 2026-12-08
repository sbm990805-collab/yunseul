import java.util.*;

/** Production-mode HTTP behavior with in-memory exchanges only. */
public class HostingHttpTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static FeatureApiTest.Exchange request(String path,String cookie,Map<String,Object> body,String origin)throws Exception{
        var x=new FeatureApiTest.Exchange(path,cookie,body);if(origin==null)x.request.remove("Origin");else x.request.set("Origin",origin);
        try{Main.api(x);}catch(IllegalArgumentException e){Main.reply(x,400,Map.of("error",e.getMessage()));}return x;
    }
    public static void main(String[] args)throws Exception{
        check(Hosting.SETTINGS.production());Main.store=new Main.Store();Hosting.bootstrap(Main.store,Map.of("CALENDAR_BOOTSTRAP_NAME","호스팅 HTTP 검증","CALENDAR_BOOTSTRAP_PASSWORD","isolated-http-secret"));
        var c=Main.store.calendars.values().iterator().next();Features.initialize(c);String origin="https://fixture.invalid";
        var anonymous=request("/api/state",null,null,null);check(anonymous.status==401&&!anonymous.text().contains(c.id));
        Map<String,Object> credentials=Map.of("name","호스팅 HTTP 검증","password","isolated-http-secret");
        check(request("/api/admin-login",null,credentials,"https://attacker.invalid").status==400);
        check(request("/api/admin-login",null,credentials,null).status==400);
        var login=request("/api/admin-login",null,credentials,origin);check(login.status==200);String cookie=login.response.getFirst("Set-Cookie");check(cookie.contains("; Secure")&&cookie.contains("HttpOnly")&&cookie.contains("SameSite=Strict"));check(login.response.getFirst("Strict-Transport-Security").equals("max-age=31536000"));
        check(request("/api/create",null,Map.of(),origin).status==403);check(Main.store.calendars.size()==1);
        var logout=request("/api/logout",login.cookie(),Map.of(),origin);check(logout.status==200&&logout.response.getFirst("Set-Cookie").contains("; Secure"));
        Hosting.attempts.clear();for(int i=0;i<20;i++)check(request("/api/admin-login",null,Map.of("name","제한 검증","password","wrong-password"),origin).status!=429);
        var limited=request("/api/admin-login",null,Map.of("name","제한 검증","password","wrong-password"),origin);check(limited.status==429&&limited.response.getFirst("Retry-After").equals("900"));
        System.out.println("PASS: production anonymous isolation, origin rejection, Secure login/logout, HSTS, disabled public creation and authentication throttling");
    }
}
