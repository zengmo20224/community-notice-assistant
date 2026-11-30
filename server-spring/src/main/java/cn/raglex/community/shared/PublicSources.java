package cn.raglex.community.shared;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Service
@Transactional(readOnly=true)
public class PublicSources {
    private static final String FIELDS="""
        n.id, v.version, v.title, v.category, coalesce(v.audience,'') as audience,
        coalesce(v.topic,'') as topic,v.issuer,v.effective_at,v.published_at,n.parent_notice_id,v.parent_version,v.summary
        """;
    private static final String VISIBLE="""
        from community_notices n
        join community_notice_versions v on v.notice_id=n.id and v.version=n.published_version
        left join community_notices parent on parent.id=n.parent_notice_id
        where n.withdrawn=0 and (n.parent_notice_id is null or
          (parent.withdrawn=0 and parent.published_version=v.parent_version))
        """;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    public PublicSources(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}

    public List<Map<String,Object>> list(){
        return db.queryForList("select "+FIELDS+VISIBLE+" order by v.published_at desc,n.id desc");
    }
    private Map<String,Object> unpack(Map<String,Object> row){
        var doc=new LinkedHashMap<>(row);
        String text=Objects.toString(doc.get("body"),"");
        doc.put("paragraphs",cn.raglex.community.notice.NoticeRules.paragraphs(text));
        try {doc.put("rules",json.readValue(Objects.toString(row.get("rules"),"[]"),new TypeReference<List<Map<String,Object>>>(){}));}
        catch(Exception error){throw new IllegalStateException("公告规则数据损坏",error);}
        return doc;
    }
    private Group group(long id){
        var target=db.queryForList("select n.id, n.parent_notice_id "+VISIBLE+" and n.id=?",id);
        if(target.isEmpty())throw new ApiError(404,"公告不存在或已撤下");
        Number parent=(Number)target.get(0).get("parent_notice_id");
        long base=parent==null?id:parent.longValue();
        var rows=db.queryForList("select "+FIELDS+",v.body,v.explanation,v.rules "+VISIBLE+
            " and (n.id=? or n.parent_notice_id=?) order by (n.parent_notice_id is not null),v.published_at,n.id",base,base);
        var docs=rows.stream().map(this::unpack).toList();
        var markers=new ArrayList<String>();
        for(var row:docs)markers.add(row.get("id")+":"+row.get("version"));
        for(var row:db.queryForList("""
                select n.id,n.published_version from community_notices n join community_notice_versions v
                on v.notice_id=n.id and v.version=n.published_version
                where n.parent_notice_id=? and n.withdrawn=1 and v.parent_version=? order by n.id
                """,base,docs.get(0).get("version"))){
            markers.add("withdrawn:"+row.get("id")+":"+row.get("published_version"));
        }
        try{
            var digest=MessageDigest.getInstance("SHA-256").digest(String.join("|",markers).getBytes(StandardCharsets.UTF_8));
            return new Group(docs,HexFormat.of().formatHex(digest));
        }catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private record Group(List<Map<String,Object>> docs,String signature){}
    public List<Map<String,Object>> documents(long id){return group(id).docs();}
    public String signature(long id){return group(id).signature();}
    public Map<String,Object> notice(long id){
        var group=group(id);
        var row=group.docs().stream().filter(d->((Number)d.get("id")).longValue()==id).findFirst().orElseThrow();
        var result=new LinkedHashMap<>(row);
        result.put("sources_signature",group.signature());
        result.put("interpretation_source","staff_approved");
        result.put("corrections",group.docs().stream().skip(1).map(this::metadata).toList());
        return result;
    }
    private Map<String,Object> metadata(Map<String,Object> doc){
        var m=new LinkedHashMap<>(doc);
        for(String k:List.of("body","rules","paragraphs","summary","explanation"))m.remove(k);
        return m;
    }
}
