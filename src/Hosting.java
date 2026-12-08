import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.net.URI;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** HTTPS 프록시 뒤의 단일 인스턴스 배포 설정. 기본 실행은 계속 로컬 전용이다. */
final class Hosting {
    record Settings(boolean production,String bind,int port,Set<String> origins) {
        static Settings from(Map<String,String> env){
            String mode=env.getOrDefault("CALENDAR_ENV","local");Main.require(Set.of("local","production").contains(mode),"CALENDAR_ENV는 local 또는 production이어야 합니다.");boolean production=mode.equals("production");
            String bind=env.getOrDefault("CALENDAR_BIND_ADDRESS",production?"0.0.0.0":"127.0.0.1");Main.require(Set.of("127.0.0.1","0.0.0.0","::1").contains(bind),"CALENDAR_BIND_ADDRESS를 확인해 주세요.");
            int port;try{port=Integer.parseInt(env.getOrDefault("PORT","8080"));}catch(NumberFormatException e){throw new IllegalArgumentException("PORT는 숫자여야 합니다.");}Main.require(port>0&&port<=65535,"PORT 범위를 확인해 주세요.");
            Set<String> origins=new LinkedHashSet<>();for(String key:List.of("CALENDAR_PUBLIC_ORIGIN","RENDER_EXTERNAL_URL")){String value=env.getOrDefault(key,"").strip();if(!value.isEmpty())origins.add(origin(value,production));}
            Main.require(!production||!origins.isEmpty(),"공개 배포에는 HTTPS 주소(CALENDAR_PUBLIC_ORIGIN 또는 RENDER_EXTERNAL_URL)가 필요합니다.");return new Settings(production,bind,port,Set.copyOf(origins));
        }
    }
    static final Settings SETTINGS=Settings.from(System.getenv());
    static String origin(String input,boolean httpsRequired){
        try{URI uri=URI.create(input);String scheme=uri.getScheme(),host=uri.getHost();Main.require(host!=null&&!host.isBlank()&&uri.getUserInfo()==null&&uri.getQuery()==null&&uri.getFragment()==null&&(uri.getPath()==null||uri.getPath().isEmpty()||uri.getPath().equals("/")),"사이트 주소는 경로 없는 출처 주소여야 합니다.");Main.require(httpsRequired?"https".equals(scheme):("https".equals(scheme)||"http".equals(scheme)),"공개 사이트 주소는 https://로 입력해 주세요.");int port=uri.getPort();Main.require(port==-1||port>0&&port<=65535,"사이트 주소의 포트를 확인해 주세요.");return scheme+"://"+(host.contains(":")&&!host.startsWith("[")?"["+host+"]":host).toLowerCase(Locale.ROOT)+(port==-1||scheme.equals("https")&&port==443||scheme.equals("http")&&port==80?"":":"+port);}
        catch(IllegalArgumentException e){throw new IllegalArgumentException("공개 사이트 주소를 확인해 주세요. HTTPS 주소와 호스트만 입력해야 합니다.");}
    }
    static boolean allowedOrigin(HttpExchange x,Settings settings){
        String origin=x.getRequestHeaders().getFirst("Origin");
        if(settings.production())return origin!=null&&settings.origins().contains(origin);
        return origin==null||origin.equals("http://"+x.getRequestHeaders().getFirst("Host"));
    }
    static String cookieSecurity(Settings settings){return settings.production()?"; Secure":"";}
    static final Set<String> AUTH_PATHS=Set.of("/api/admin-login","/api/login","/api/join","/api/pin/enroll","/api/demo/start");
    static final Map<String,Deque<Instant>> attempts=new LinkedHashMap<>();
    static synchronized boolean takeAttempt(String key,Instant now,int limit,Duration window){
        attempts.entrySet().removeIf(entry->entry.getValue().isEmpty()||!entry.getValue().peekLast().plus(window).isAfter(now));
        Deque<Instant> bucket=attempts.get(key);if(bucket==null){if(attempts.size()>=10000)return false;bucket=new ArrayDeque<>();attempts.put(key,bucket);}
        while(!bucket.isEmpty()&&!bucket.peekFirst().plus(window).isAfter(now))bucket.removeFirst();if(bucket.size()>=limit)return false;bucket.addLast(now);return true;
    }
    static boolean allowAuthentication(HttpExchange x,String path,Map<String,Object> body){
        if(!SETTINGS.production()||!AUTH_PATHS.contains(path))return true;
        String name=Main.field(body,"name",40).toLowerCase(Locale.ROOT);String digest=Features.digest(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        // 브라우저가 지정한 전달 헤더를 신뢰하지 않는다. 프록시 환경에서도 이름별 제한은 유지한다.
        return takeAttempt("identity:"+digest,Instant.now(),20,Duration.ofMinutes(15));
    }
    static void bootstrap(Main.Store store,Map<String,String> env)throws Exception{
        if(!store.calendars.isEmpty())return;
        String name=env.getOrDefault("CALENDAR_BOOTSTRAP_NAME","").strip(),password=env.getOrDefault("CALENDAR_BOOTSTRAP_PASSWORD",""),title=env.getOrDefault("CALENDAR_BOOTSTRAP_TITLE","대공사격 일정 조율표").strip();
        Main.require(!name.isEmpty()&&name.length()<=40,"첫 배포에는 CALENDAR_BOOTSTRAP_NAME이 필요합니다.");Main.require(password.length()>=12&&password.length()<=128,"첫 배포 관리자 비밀번호는 12~128자로 직접 설정해야 합니다.");Main.require(!title.isEmpty()&&title.length()<=80,"초기 캘린더 제목을 확인해 주세요.");
        Main.Calendar calendar=new Main.Calendar();calendar.id=Main.id();calendar.name=title;String salt=Main.id();Main.Member admin=new Main.Member(Main.id(),name,salt,Main.hash(password,salt),true,"APPROVED",true);calendar.members.put(admin.id(),admin);Main.ensureInviteCode(calendar,Instant.now());store.calendars.put(calendar.id,calendar);
    }
    static final class DataLock implements AutoCloseable {
        final FileChannel channel;final FileLock lock;
        DataLock(Path data)throws IOException{Files.createDirectories(data);Path path=data.resolve(".instance.lock");channel=FileChannel.open(path,StandardOpenOption.CREATE,StandardOpenOption.WRITE);Backups.privatePath(path,false);FileLock acquired;
            try{acquired=channel.tryLock();}catch(OverlappingFileLockException e){channel.close();throw new IOException("같은 데이터 폴더를 사용하는 서버가 이미 실행 중입니다.");}catch(IOException|RuntimeException e){channel.close();throw e;}
            if(acquired==null){channel.close();throw new IOException("같은 데이터 폴더를 사용하는 서버가 이미 실행 중입니다.");}lock=acquired;
        }
        public void close()throws IOException{try{lock.release();}finally{channel.close();}}
    }
}
