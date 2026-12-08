import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.zip.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;

/** Artifact Tool로 만든 서식에 현재 일정을 채운다. 외부 서비스나 추가 런타임이 필요 없다. */
final class ExcelReport {
    static final String NS="http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    static String xmlText(String input){
        StringBuilder out=new StringBuilder();input.codePoints().filter(cp->cp==9||cp==10||cp==13||(cp>=32&&cp<=0xD7FF)||(cp>=0xE000&&cp<=0xFFFD)||(cp>=0x10000&&cp<=0x10FFFF)).forEach(out::appendCodePoint);return out.toString();
    }
    static Element cell(Document doc,String address,String style,Object value){
        Element cell=doc.createElementNS(NS,"c");cell.setAttribute("r",address);if(!style.isEmpty())cell.setAttribute("s",style);
        if(value instanceof Number){Element v=doc.createElementNS(NS,"v");v.setTextContent(value.toString());cell.appendChild(v);}
        else{cell.setAttribute("t","inlineStr");Element is=doc.createElementNS(NS,"is"),t=doc.createElementNS(NS,"t");t.setAttributeNS(XMLConstants.XML_NS_URI,"xml:space","preserve");t.setTextContent(xmlText(Objects.toString(value,"")));is.appendChild(t);cell.appendChild(is);}
        return cell;
    }
    static long date(LocalDate date){return ChronoUnit.DAYS.between(LocalDate.of(1899,12,30),date)-(date.isBefore(LocalDate.of(1900,3,1))?1:0);}
    static Object time(String iso,boolean allDay){return allDay?"":LocalDateTime.parse(iso).toLocalTime().toSecondOfDay()/86400.0;}
    static byte[] generate(Main.Calendar calendar,Main.Member viewer,YearMonth month,boolean includeOther)throws Exception{
        Main.require(viewer!=null&&Main.approved(viewer)&&viewer.admin(),"관리자만 일정표 엑셀을 저장할 수 있습니다.");
        Main.require(month.getYear()>=1900&&month.getYear()<=2200,"보고할 연도를 확인해 주세요.");
        // PDF와 같은 월 경계 및 포함 범위를 사용한다. 원래 일정의 전체 날짜는 유지한다.
        var from=month.atDay(1).atStartOfDay();var until=month.plusMonths(1).atDay(1).atStartOfDay();
        List<Main.Event> events=calendar.events.values().stream().filter(Operations::active).filter(e->includeOther||Main.eventCategory(e).equals("SHOOTING"))
            .filter(e->LocalDateTime.parse(e.start()).isBefore(until)&&LocalDateTime.parse(e.end()).isAfter(from))
            .sorted(Comparator.comparing(Main.Event::start).thenComparing(Main.Event::id)).toList();
        Map<String,byte[]> entries=new LinkedHashMap<>();
        try(ZipInputStream in=new ZipInputStream(Files.newInputStream(Path.of("resources/schedule-template.xlsx")))){
            for(ZipEntry entry;(entry=in.getNextEntry())!=null;)entries.put(entry.getName(),in.readAllBytes());
        }
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        Document doc=factory.newDocumentBuilder().parse(new ByteArrayInputStream(entries.get("xl/worksheets/sheet1.xml")));
        Element data=(Element)doc.getElementsByTagNameNS(NS,"sheetData").item(0);Element sample=null;
        for(Node n=data.getFirstChild();n!=null;n=n.getNextSibling())if(n instanceof Element el&&el.getAttribute("r").equals("7"))sample=el;
        Main.require(sample!=null,"엑셀 보고서 서식을 확인해 주세요.");
        List<String> styles=new ArrayList<>();NodeList cells=sample.getElementsByTagNameNS(NS,"c");for(int col=0;col<12;col++)styles.add(((Element)cells.item(col)).getAttribute("s"));
        data.removeChild(sample);
        for(Node n=data.getFirstChild();n!=null;n=n.getNextSibling())if(n instanceof Element row){
            String number=row.getAttribute("r");String text=switch(number){case "2"->calendar.name;case "3"->month+" · "+(includeOther?"사격 + 회의·기타 일정":"사격 일정만")+" · "+events.size()+"건";case "4"->"생성: "+LocalDateTime.now(Main.ZONE).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))+" (한국 시간) · "+viewer.name();default->null;};
            if(text!=null){Element old=(Element)row.getElementsByTagNameNS(NS,"c").item(0);Element next=cell(doc,"A"+number,old.getAttribute("s"),text);row.replaceChild(next,old);}
        }
        int rowNumber=7;
        for(Main.Event event:events){
            var range=Main.rangeFor(calendar,event);boolean shooting=Main.eventCategory(event).equals("SHOOTING");
            var owner=calendar.members.get(event.owner());
            Object[] values={Main.eventUnit(event),event.title(),(shooting?"사격":"회의·기타")+" · "+Operations.phaseLabel(event),shooting&&range!=null?range.code():"",shooting&&range!=null?range.name():"",date(LocalDate.parse(event.start().substring(0,10))),date(LocalDate.parse(Main.eventEndDate(event))),time(event.start(),shooting||event.allDay()),time(event.end(),shooting||event.allDay()),shooting?"":event.location(),Main.displayName(calendar,viewer,event.owner(),owner==null?"이전 담당자":owner.name()),event.memo()};
            Element row=doc.createElementNS(NS,"row");row.setAttribute("r",String.valueOf(rowNumber));row.setAttribute("ht","34");row.setAttribute("customHeight","1");
            // 긴 제목/메모도 셀 안에서 확인할 수 있도록 내용에 맞춰 높이를 늘린다.
            int lines=1;for(int col:new int[]{0,1,4,9,10,11}){String text=Objects.toString(values[col],"");int chars=col==11?28:col==1?20:14;int count=0;for(String line:text.split("\\n",-1))count+=Math.max(1,(line.length()+chars-1)/chars);lines=Math.max(lines,count);}row.setAttribute("ht",String.valueOf(Math.min(409,Math.max(34,lines*17+8))));
            for(int col=0;col<12;col++)row.appendChild(cell(doc,""+(char)('A'+col)+rowNumber,styles.get(col),values[col]));data.appendChild(row);rowNumber++;
        }
        if(events.isEmpty()){Element row=doc.createElementNS(NS,"row");row.setAttribute("r","7");row.appendChild(cell(doc,"A7",styles.get(0),"등록된 일정이 없습니다."));data.appendChild(row);rowNumber=8;}
        NodeList dimensions=doc.getElementsByTagNameNS(NS,"dimension");if(dimensions.getLength()>0)((Element)dimensions.item(0)).setAttribute("ref","A1:L"+(rowNumber-1));
        // 월별 목록 전체에 Excel 필터를 제공한다.
        Element filter=doc.createElementNS(NS,"autoFilter");filter.setAttribute("ref","A6:L"+(rowNumber-1));data.getParentNode().insertBefore(filter,data.getNextSibling());
        var transformers=TransformerFactory.newInstance();transformers.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");transformers.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET,"");var transformer=transformers.newTransformer();transformer.setOutputProperty(OutputKeys.ENCODING,"UTF-8");
        ByteArrayOutputStream xml=new ByteArrayOutputStream();transformer.transform(new DOMSource(doc),new StreamResult(xml));entries.put("xl/worksheets/sheet1.xml",xml.toByteArray());
        ByteArrayOutputStream output=new ByteArrayOutputStream();try(ZipOutputStream zip=new ZipOutputStream(output)){for(var entry:entries.entrySet()){zip.putNextEntry(new ZipEntry(entry.getKey()));zip.write(entry.getValue());zip.closeEntry();}}return output.toByteArray();
    }
}
