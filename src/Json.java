import java.util.*;

/** 이 API에서 사용하는 JSON 객체·배열·문자열·불리언을 처리한다. */
final class Json {
    private final String text; private int pos;
    private Json(String text) { this.text=text; }
    static Map<String,Object> parse(String text) {
        Json parser=new Json(text); Object result=parser.value(0); parser.space();
        if(parser.pos!=text.length() || !(result instanceof Map))throw new IllegalArgumentException("JSON 객체가 필요합니다.");
        @SuppressWarnings("unchecked") Map<String,Object> map=(Map<String,Object>)result; return map;
    }
    void space(){while(pos<text.length() && Character.isWhitespace(text.charAt(pos)))pos++;}
    char take(){if(pos>=text.length())throw new IllegalArgumentException("JSON 형식이 올바르지 않습니다.");return text.charAt(pos++);}
    void expect(char c){space();if(take()!=c)throw new IllegalArgumentException("JSON 형식이 올바르지 않습니다.");}
    Object value(int depth){
        if(depth>20)throw new IllegalArgumentException("JSON 중첩이 너무 깊습니다.");space();if(pos>=text.length())throw new IllegalArgumentException("JSON이 비어 있습니다.");
        char c=text.charAt(pos);
        if(c=='"')return string();
        if(c=='{'){pos++;Map<String,Object> m=new LinkedHashMap<>();space();if(pos<text.length() && text.charAt(pos)=='}'){pos++;return m;}while(true){space();String key=string();expect(':');m.put(key,value(depth+1));space();char next=take();if(next=='}')return m;if(next!=',')throw new IllegalArgumentException("JSON 형식 오류");}}
        if(c=='['){pos++;List<Object> a=new ArrayList<>();space();if(pos<text.length()&&text.charAt(pos)==']'){pos++;return a;}while(true){a.add(value(depth+1));space();char next=take();if(next==']')return a;if(next!=',')throw new IllegalArgumentException("JSON 형식 오류");}}
        for(String literal:List.of("true","false","null"))if(text.startsWith(literal,pos)){pos+=literal.length();return literal.equals("null")?null:Boolean.valueOf(literal);}
        throw new IllegalArgumentException("지원하지 않는 JSON 값입니다.");
    }
    String string(){
        if(take()!='"')throw new IllegalArgumentException("문자열이 필요합니다.");StringBuilder b=new StringBuilder();
        while(true){char c=take();if(c=='"')return b.toString();if(c<32)throw new IllegalArgumentException("JSON 문자열 오류");
            if(c=='\\'){c=take();switch(c){case '"','\\','/'->b.append(c);case 'n'->b.append('\n');case 'r'->b.append('\r');case 't'->b.append('\t');case 'b'->b.append('\b');case 'f'->b.append('\f');case 'u'->{if(pos+4>text.length())throw new IllegalArgumentException("유니코드 오류");try{b.append((char)Integer.parseInt(text.substring(pos,pos+4),16));}catch(NumberFormatException e){throw new IllegalArgumentException("유니코드 오류");}pos+=4;}default->throw new IllegalArgumentException("문자열 이스케이프 오류");}}else b.append(c);
        }
    }
    static String write(Object o){
        if(o==null)return "null";if(o instanceof Boolean || o instanceof Number)return o.toString();
        if(o instanceof Map<?,?> m){StringJoiner j=new StringJoiner(",","{","}");m.forEach((k,v)->j.add(write(k.toString())+":"+write(v)));return j.toString();}
        if(o instanceof Iterable<?> a){StringJoiner j=new StringJoiner(",","[","]");for(Object v:a)j.add(write(v));return j.toString();}
        StringBuilder b=new StringBuilder("\"");for(char c:o.toString().toCharArray()){switch(c){case '"'->b.append("\\\"");case '\\'->b.append("\\\\");case '\n'->b.append("\\n");case '\r'->b.append("\\r");case '\t'->b.append("\\t");default->{if(c<32)b.append(String.format("\\u%04x",(int)c));else b.append(c);}}}return b.append('"').toString();
    }
}
