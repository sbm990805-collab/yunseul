import java.nio.file.*;import java.time.*;import java.util.*;import java.util.concurrent.*;
/** Independent authenticated clients represented by memory exchanges. No listening socket. */
public class ReliabilityTest{
 static void check(boolean value){if(!value)throw new AssertionError();}
 static FeatureApiTest.Exchange call(String path,String token,Map<String,Object> body)throws Exception{return FeatureApiTest.call(path,token==null?null:"session="+token,body);}
 static Map<String,Object> event(Main.Calendar c,String token){return new HashMap<>(Map.of("clientId",token,"category","SHOOTING","unitName","가상부대","title","동시 저장","startDate","2026-11-03","endDate","2026-11-05","rangeId",c.ranges.get(0).id()));}
 static Main.Member member(String id,boolean admin){return new Main.Member(id,id,"","fixture",admin,"APPROVED",false);}
 public static void main(String[] args)throws Exception{
  check(!Main.DATA.equals(Path.of("data")));Files.createDirectories(Main.DATA.resolve("reports"));Main.store=new Main.Store();Main.Calendar c=new Main.Calendar();c.id="reliability-fixture";c.name="격리 검증";Main.ensureInviteCode(c,Instant.now());Features.initialize(c);Main.store.calendars.put(c.id,c);
  for(var m:List.of(member("admin",true),member("one",false),member("two",false),member("three",false))){c.members.put(m.id(),m);Main.sessions.put(m.id(),new Main.Session(c.id,m.id(),Instant.now().plusSeconds(600)));}Main.sessions.put("one-other-device",new Main.Session(c.id,"one",Instant.now().plusSeconds(600)));
  Map<String,Object> payload=event(c,"a".repeat(32));
  try(var pool=Executors.newFixedThreadPool(2)){
   var a=pool.submit(()->call("/api/event","one",payload));var b=pool.submit(()->call("/api/event","one-other-device",payload));check(a.get().status==200&&b.get().status==200);
  }
  check(c.events.size()==1&&c.history.stream().filter(h->h.action().equals("CREATE")).count()==1);check(call("/api/event","one",payload).status==200&&c.events.size()==1);
  var altered=new HashMap<>(payload);altered.put("title","동일 요청 토큰의 다른 내용");check(call("/api/event","one",altered).status==400&&c.events.size()==1);
  var restored=Backups.deserialize(Backups.serialize(c));Main.store.calendars.put(c.id,restored);check(call("/api/event","one",payload).status==200&&restored.events.size()==1);c=restored;
  check(call("/api/event","two",payload).status==200&&c.events.size()==2);var owned=c.events.values().stream().filter(e->e.owner().equals("one")).findFirst().orElseThrow();
  Map<String,Object> update=new HashMap<>(payload);update.remove("clientId");update.put("id",owned.id());update.put("version",Features.version(owned));var update2=new HashMap<>(update);update.put("title","첫 기기의 수정");update2.put("title","다른 기기의 수정");
  try(var pool=Executors.newFixedThreadPool(2)){var a=pool.submit(()->call("/api/event","one",update));var b=pool.submit(()->call("/api/event","one-other-device",update2));var statuses=List.of(a.get().status,b.get().status);check(statuses.contains(200)&&statuses.contains(400));}
  check(call("/api/event","two",update).status==400);
  // A failed disk write must undo events, audit entries and notification changes in memory.
  Main.save();byte[] saved=Files.readAllBytes(Main.DATA.resolve("store.bin"));int count=c.events.size(),history=c.history.size();Files.createDirectory(Main.DATA.resolve("store.tmp"));boolean failed=false;
  try{call("/api/event","one",event(c,"b".repeat(32)));}catch(java.io.IOException expected){failed=true;}finally{Files.delete(Main.DATA.resolve("store.tmp"));}
  check(failed);c=Main.store.calendars.get(c.id);check(c.events.size()==count&&c.history.size()==history&&!c.creationReceipts.containsKey("one:"+"b".repeat(32)));check(Arrays.equals(saved,Files.readAllBytes(Main.DATA.resolve("store.bin"))));
  var deleteTarget=c.events.values().stream().filter(e->e.owner().equals("one")).findFirst().orElseThrow();Files.createDirectory(Main.DATA.resolve("store.tmp"));failed=false;
  try{call("/api/delete","one",Map.of("id",deleteTarget.id(),"version",Features.version(deleteTarget)));}catch(java.io.IOException expected){failed=true;}finally{Files.delete(Main.DATA.resolve("store.tmp"));}
  check(failed);c=Main.store.calendars.get(c.id);check(c.events.containsKey(deleteTarget.id())&&c.history.size()==history);check(Arrays.equals(saved,Files.readAllBytes(Main.DATA.resolve("store.bin"))));
  check(call("/api/contact","one",Map.of("peerId","two","alias","나만 보는 별칭","memo","PRIVATE-ONE-MEMO")).status==200);check(!call("/api/chat","two",null).text().contains("PRIVATE-ONE-MEMO"));check(call("/api/chat","one",null).text().contains("PRIVATE-ONE-MEMO"));
  check(call("/api/chat/send","one",Map.of("peerId","two","message","ONLY-ONE-TWO","clientId","one-two")).status==200);check(call("/api/chat/send","two",Map.of("peerId","three","message","ONLY-TWO-THREE","clientId","two-three")).status==200);
  String thread=call("/api/chat/thread","one",Map.of("peerId","two","markRead",false)).text();check(thread.contains("ONLY-ONE-TWO")&&!thread.contains("ONLY-TWO-THREE"));
  check(call("/api/chat","two",null).text().contains("\"unread\":1"));check(call("/api/chat/thread","two",Map.of("peerId","one","markRead",true)).status==200);check(!call("/api/chat","two",null).text().contains("\"unread\":1"));
  int delivered=c.chatMessages.size();check(call("/api/chat/send","one",Map.of("peerId","two","message","ONLY-ONE-TWO","clientId","one-two")).status==200&&c.chatMessages.size()==delivered);check(call("/api/chat/send","one",Map.of("peerId","two","message","altered retry","clientId","one-two")).status==400);
  int messageCount=c.chatMessages.size();Files.createDirectory(Main.DATA.resolve("store.tmp"));failed=false;
  try{call("/api/chat/send","one",Map.of("peerId","two","message","UNSAVED-CHAT","clientId","failed-chat"));}catch(java.io.IOException expected){failed=true;}finally{Files.delete(Main.DATA.resolve("store.tmp"));}
  check(failed);c=Main.store.calendars.get(c.id);check(c.chatMessages.size()==messageCount&&c.chatMessages.stream().noneMatch(m->m.body().equals("UNSAVED-CHAT")));
  Main.Calendar foreign=new Main.Calendar();foreign.id="foreign";foreign.members.put("outside",member("outside",true));Features.initialize(foreign);Main.store.calendars.put(foreign.id,foreign);
  check(call("/api/chat/thread","one",Map.of("peerId","outside")).status==400);check(call("/api/contact","one",Map.of("peerId","outside","memo","blocked")).status==400);check(call("/api/state",null,null).status==401);check(call("/api/report","one",null).status==400);check(call("/api/backups","one",null).status==400);
  Planning.createPoll(c,c.members.get("one"),Map.of("title","복구할 투표","closesOn",LocalDate.now(Main.ZONE).toString(),"options",List.of(LocalDate.now(Main.ZONE).plusDays(1).toString(),LocalDate.now(Main.ZONE).plusDays(2).toString())));String pollId=c.polls.keySet().iterator().next();
  Main.publishNotice(c,c.members.get("admin"),"복구할 공지",false);String backup=Backups.create(c,Main.DATA,"manual",Instant.now());var originalMembers=new LinkedHashMap<>(c.members);var originalChat=new ArrayList<>(c.chatMessages);var originalNotes=Backups.serialize(c);c.polls.clear();c.notices.clear();c.events.clear();c.chatMessages.clear();c.contacts.clear();
  Main.Calendar recovered=Backups.restore(c,c.members.get("admin"),Main.DATA,backup);check(recovered.polls.containsKey(pollId)&&!recovered.notices.isEmpty()&&recovered.events.size()==count&&recovered.chatMessages.equals(originalChat)&&recovered.members.equals(originalMembers));check(recovered.contacts.get("one").get("two").memo().equals("PRIVATE-ONE-MEMO"));
  System.out.println("PASS: two-client concurrent creation/retry/restart deduplication, scoped request tokens, edit conflicts, failed-save rollback, private aliases/chat isolation, role denials, backup restore including polls/chat/notes and account preservation");
 }
}
