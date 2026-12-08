import java.time.Instant;
import java.nio.file.*;
import java.io.*;
public class InviteCodeTest {
    public static void main(String[] args) throws Exception {
        if(args.length>0) {
            Path file=Path.of(args[0]); Main.Store store;
            try(var in=new ObjectInputStream(Files.newInputStream(file))){store=(Main.Store)in.readObject();}
            for(Main.Calendar c:store.calendars.values())c.inviteCodeExpiresAt="2000-01-01T00:00:00Z";
            try(var out=new ObjectOutputStream(Files.newOutputStream(file))){out.writeObject(store);}
            return;
        }
        Main.Calendar c=new Main.Calendar(); c.id="stable-calendar-id";
        Instant now=Instant.parse("2026-10-19T00:00:00Z");
        if(!Main.ensureInviteCode(c,now))throw new AssertionError();
        String first=c.inviteCode;
        if(!c.inviteCodeExpiresAt.equals(now.plusSeconds(3600).toString()))throw new AssertionError();
        if(Main.ensureInviteCode(c,now.plusSeconds(3599)))throw new AssertionError();
        if(!Main.ensureInviteCode(c,now.plusSeconds(3600)))throw new AssertionError();
        if(first.equals(c.inviteCode)||!c.id.equals("stable-calendar-id"))throw new AssertionError();
        String second=c.inviteCode;
        if(!Main.ensureInviteCode(c,now.plusSeconds(86400))||second.equals(c.inviteCode))throw new AssertionError();
        System.out.println("PASS: 1시간 경계, 만료 코드 교체, 캘린더 식별자 유지");
    }
}
