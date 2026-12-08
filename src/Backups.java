import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** 외부 연결 없이 캘린더별 ZIP 백업. 복원은 계정과 접근 권한을 보존한다. */
final class Backups {
    static final long LIMIT=256L*1024*1024;
    static Path directory(Main.Calendar c,Path root){return root.resolve("backups/calendars").resolve(c.id);}
    static void privatePath(Path path,boolean dir)throws IOException{try{Files.setPosixFilePermissions(path,PosixFilePermissions.fromString(dir?"rwx------":"rw-------"));}catch(UnsupportedOperationException ignored){}}
    static byte[] serialize(Main.Calendar c)throws IOException{var bytes=new ByteArrayOutputStream();try(var out=new ObjectOutputStream(bytes)){out.writeObject(c);}return bytes.toByteArray();}
    static Main.Calendar deserialize(byte[] bytes)throws Exception{
        try(var input=new ObjectInputStream(new ByteArrayInputStream(bytes))){
            input.setObjectInputFilter(info->{
                if(info.depth()>100||info.references()>2_000_000||info.streamBytes()>LIMIT||info.arrayLength()>2_000_000)return ObjectInputFilter.Status.REJECTED;
                Class<?> type=info.serialClass();if(type==null)return ObjectInputFilter.Status.UNDECIDED;
                while(type.isArray())type=type.getComponentType();String name=type.getName();
                return type.isPrimitive()||name.startsWith("Main$")||name.startsWith("Features$")||name.startsWith("Planning$")||name.startsWith("Operations$")||name.startsWith("java.lang.")||name.startsWith("java.util.")?ObjectInputFilter.Status.ALLOWED:ObjectInputFilter.Status.REJECTED;
            });
            Object data=input.readObject();Main.require(data instanceof Main.Calendar,"백업 형식을 확인해 주세요.");return (Main.Calendar)data;
        }
    }
    static void entry(ZipOutputStream zip,String name,byte[] bytes)throws IOException{zip.putNextEntry(new ZipEntry(name));zip.write(bytes);zip.closeEntry();}
    static String create(Main.Calendar c,Path root,String kind,Instant now)throws Exception{
        Main.require(Set.of("daily","manual","before-restore").contains(kind),"백업 종류를 확인해 주세요.");Path dir=directory(c,root);Files.createDirectories(dir);privatePath(dir,true);
        String filename=LocalDateTime.ofInstant(now,Main.ZONE).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+"-"+kind+"-"+Main.id()+".zip";Path temp=Files.createTempFile(dir,"backup-",".tmp");privatePath(temp,false);
        try{
            byte[] calendar=serialize(c);Main.require(calendar.length<=LIMIT,"백업할 데이터가 너무 큽니다.");
            Map<String,Object> manifest=Map.of("format","1","calendarId",c.id,"createdAt",now.toString(),"kind",kind,"calendarSha256",Features.digest(calendar));
            try(var zip=new ZipOutputStream(Files.newOutputStream(temp))){
                entry(zip,"manifest.json",Json.write(manifest).getBytes(StandardCharsets.UTF_8));entry(zip,"calendar.bin",calendar);
                long total=calendar.length;int count=0;
                for(String scope:List.of("pdf","final")){Path reports=root.resolve("reports").resolve(scope).resolve(c.id);if(!Files.isDirectory(reports))continue;
                    try(var files=Files.list(reports)){for(Path file:files.filter(p->p.getFileName().toString().endsWith(".pdf")).sorted().toList()){
                        Main.require(++count<=5000,"보고서 파일이 너무 많습니다.");long size=Files.size(file);total+=size;Main.require(total<=LIMIT,"백업은 256MB까지 지원합니다.");entry(zip,scope+"/"+file.getFileName(),Files.readAllBytes(file));
                    }}
                }
            }
            Path target=dir.resolve(filename);Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE);privatePath(target,false);return filename;
        }finally{Files.deleteIfExists(temp);}
    }
    static void daily(Main.Calendar c,Path root,Instant now)throws Exception{
        String prefix=LocalDate.ofInstant(now,Main.ZONE).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)+"-";
        Path dir=directory(c,root);if(Files.isDirectory(dir))try(var files=Files.list(dir)){if(files.anyMatch(p->p.getFileName().toString().startsWith(prefix)&&p.getFileName().toString().contains("-daily-")&&p.toString().endsWith(".zip")))return;}
        create(c,root,"daily",now);
    }
    static Path selected(Main.Calendar c,Path root,String id){Main.require(id.matches("[0-9]{8}-[0-9]{6}-(daily|manual|before-restore)-[a-f0-9]{32}\\.zip"),"백업 파일을 확인해 주세요.");return directory(c,root).resolve(id);}
    static List<Object> list(Main.Calendar c,Path root)throws IOException{
        Path dir=directory(c,root);if(!Files.isDirectory(dir))return List.of();List<Object> result=new ArrayList<>();
        try(var files=Files.list(dir)){for(Path file:files.filter(p->p.toString().endsWith(".zip")).sorted(Comparator.reverseOrder()).toList()){
            String name=file.getFileName().toString();if(!name.matches("[0-9]{8}-[0-9]{6}-(daily|manual|before-restore)-[a-f0-9]{32}\\.zip"))continue;
            result.add(Map.of("id",name,"at",Files.getLastModifiedTime(file).toInstant().toString(),"kind",name.contains("-before-restore-")?"before-restore":name.contains("-manual-")?"manual":"daily","bytes",Files.size(file)));
        }}return result;
    }
    record Loaded(Main.Calendar calendar,Map<String,byte[]> reports){}
    static Loaded read(Main.Calendar current,Path root,String id)throws Exception{
        Path file=selected(current,root,id);Main.require(Files.isRegularFile(file)&&Files.size(file)<=LIMIT,"백업 파일을 찾을 수 없거나 크기가 너무 큽니다.");
        Map<String,byte[]> entries=new LinkedHashMap<>();long total=0;
        try(var zip=new ZipInputStream(Files.newInputStream(file))){ZipEntry entry;while((entry=zip.getNextEntry())!=null){String name=entry.getName();
            Main.require(entries.size()<5002&&!entries.containsKey(name),"백업 항목이 중복되거나 너무 많습니다.");
            Main.require(name.equals("manifest.json")||name.equals("calendar.bin")||name.matches("pdf/[0-9]{4}-[0-9]{2}\\.pdf")||name.matches("final/[a-f0-9]{32}\\.pdf"),"허용되지 않은 백업 항목입니다.");
            long available=LIMIT-total;Main.require(available>0,"백업 크기 제한을 초과했습니다.");byte[] bytes=zip.readNBytes((int)Math.min(available+1,Integer.MAX_VALUE));total+=bytes.length;Main.require(total<=LIMIT,"백업 크기 제한을 초과했습니다.");entries.put(name,bytes);
        }}
        Main.require(entries.containsKey("manifest.json")&&entries.containsKey("calendar.bin"),"백업 필수 항목이 없습니다.");Map<String,Object> manifest=Json.parse(new String(entries.remove("manifest.json"),StandardCharsets.UTF_8));byte[] bytes=entries.remove("calendar.bin");
        Main.require(current.id.equals(manifest.get("calendarId"))&&"1".equals(manifest.get("format"))&&Features.digest(bytes).equals(manifest.get("calendarSha256")),"다른 캘린더의 백업이거나 손상된 파일입니다.");
        Main.Calendar snapshot=deserialize(bytes);Main.require(current.id.equals(snapshot.id),"다른 캘린더의 백업은 복원할 수 없습니다.");Features.initialize(snapshot);
        for(Main.Event event:snapshot.events.values())Main.require(current.members.containsKey(event.owner()),"현재 존재하지 않는 참여자의 일정이 포함되어 있습니다.");
        for(var report:snapshot.monthReports.values()){Main.require(report.file().matches("[a-f0-9]{32}\\.pdf"),"확정 보고서 경로를 확인해 주세요.");Main.require(entries.containsKey("final/"+report.file())||Main.validPdf(root.resolve("reports/final").resolve(current.id).resolve(report.file())),"백업에 확정 PDF가 누락되어 있습니다.");}
        for(var entry:entries.entrySet()){Main.require(entry.getValue().length>5&&new String(entry.getValue(),0,5,StandardCharsets.US_ASCII).equals("%PDF-"),"백업의 PDF가 손상되었습니다.");Path target=reportPath(current,root,entry.getKey());if(Files.exists(target))Main.require(Arrays.equals(Files.readAllBytes(target),entry.getValue()),"기존 보고서와 백업 파일이 다릅니다. 현재 데이터는 유지됩니다.");}
        return new Loaded(snapshot,entries);
    }
    static Path reportPath(Main.Calendar c,Path root,String entry){String[] parts=entry.split("/",2);return root.resolve("reports").resolve(parts[0]).resolve(c.id).resolve(parts[1]);}
    static Main.Calendar restore(Main.Calendar current,Main.Member admin,Path root,String id)throws Exception{
        Main.require(admin.admin(),"관리자만 백업을 복원할 수 있습니다.");Loaded loaded=read(current,root,id);Main.Calendar snapshot=loaded.calendar();
        create(current,root,"before-restore",Instant.now());
        // 현재 계정·비밀번호·PIN·역할·참여 승인·초대 코드·보안 실패 기록을 그대로 둔다.
        Main.Calendar restored=deserialize(serialize(current));
        restored.name=snapshot.name;restored.notice=snapshot.notice;restored.deadline=snapshot.deadline;restored.report="";
        restored.unitName=snapshot.unitName;restored.selectedDate=snapshot.selectedDate;restored.selectedEndDate=snapshot.selectedEndDate;restored.selectedRangeId=snapshot.selectedRangeId;
        restored.polls=snapshot.polls;restored.events=snapshot.events;restored.ranges=snapshot.ranges;restored.notices=snapshot.notices;restored.chatMessages=snapshot.chatMessages;restored.contacts=snapshot.contacts;restored.unitRoster=snapshot.unitRoster;restored.monthReports=snapshot.monthReports;
        Set<String> ids=new HashSet<>();for(var h:restored.history)ids.add(h.id());for(var h:snapshot.history)if(ids.add(h.id()))restored.history.add(h);restored.history.sort(Comparator.comparing(Features.Change::at).reversed());
        restored.changeRequests.replaceAll((key,r)->r.status().equals("PENDING")?new Features.Request(r.id(),r.requester(),r.at(),r.action(),r.before(),r.after(),r.reason(),"CANCELLED",admin.id(),Instant.now().toString()):r);
        Operations.afterRestore(restored);Features.audit(restored,admin,"BACKUP_RESTORED",null,null,id);
        for(var entry:loaded.reports().entrySet()){Path target=reportPath(restored,root,entry.getKey());if(Files.exists(target))continue;Files.createDirectories(target.getParent());Path temp=Files.createTempFile(target.getParent(),"restore-",".tmp");try{Files.write(temp,entry.getValue());Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temp);}}
        return restored;
    }
    static boolean handle(HttpExchange x,Main.Calendar c,Main.Member me,String path,boolean post,Map<String,Object> body)throws Exception{
        if(!path.startsWith("/api/backups"))return false;Main.require(me.admin(),"관리자만 백업을 관리할 수 있습니다.");
        if(path.equals("/api/backups")&&!post){Main.reply(x,200,Map.of("items",list(c,Main.DATA)));return true;}
        if(path.equals("/api/backups/create")&&post){String id=create(c,Main.DATA,"manual",Instant.now());Features.audit(c,me,"BACKUP_CREATED",null,null,id);Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        if(path.equals("/api/backups/restore")&&post){
            Main.require(Main.needed(body,"confirmation",10).equals("복원"),"확인 문구 ‘복원’을 입력해 주세요.");
            String password=Main.needed(body,"password",128);Main.require(MessageDigest.isEqual(Main.hash(password,me.salt()).getBytes(StandardCharsets.US_ASCII),me.hash().getBytes(StandardCharsets.US_ASCII)),"관리자 비밀번호를 확인해 주세요.");
            Main.Calendar restored=restore(c,me,Main.DATA,Main.needed(body,"id",100));Main.store.calendars.put(c.id,restored);
            try{Main.save();}catch(Exception e){Main.store.calendars.put(c.id,c);throw e;}
            Main.sessions.entrySet().removeIf(e->e.getValue().calendar().equals(c.id)&&!e.getKey().equals(Main.token(x)));Main.presence.entrySet().removeIf(e->{Main.Session session=Main.sessions.get(e.getValue().token());return session==null||session.calendar().equals(c.id);});Main.reply(x,200,Map.of("ok",true));return true;
        }
        return false;
    }
}
