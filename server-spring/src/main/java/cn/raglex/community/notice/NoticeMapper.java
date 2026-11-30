package cn.raglex.community.notice;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface NoticeMapper extends BaseMapper<NoticeRow> {
    String STAFF_COLUMNS = """
        select n.id,n.parent_notice_id,n.revision,n.published_version,n.withdrawn,v.version,v.title,
               v.category,coalesce(v.audience,'') as audience,coalesce(v.topic,'') as topic,
               v.published_at,v.parent_version,v.issuer,v.effective_at
        """;
    String STAFF_JOIN = """
        from community_notices n join community_notice_versions v
          on v.notice_id=n.id and v.version=n.draft_version
        """;
    @Select(STAFF_COLUMNS + STAFF_JOIN + " order by n.id desc")
    List<Map<String, Object>> listStaff();

    String PAGE_FILTERS = """
        <where>
            <if test="pattern != null">v.title like #{pattern} escape '!'</if>
            <choose>
                <when test="status == 0">and n.withdrawn=false and n.published_version is null</when>
                <when test="status == 1">and n.withdrawn=false and n.published_version=v.version</when>
                <when test="status == 2">and n.withdrawn=false and n.published_version != v.version</when>
                <when test="status == 3">and n.withdrawn=true</when>
            </choose>
        </where>
        """;

    /**
     * Adapted from 芋道 (iocoder), yudao-module-system NoticeMapper.selectPage,
     * revision 8e43004cf68a405cd3485f98f8a539b97ca6544a.
     * Uses its optional title/status conditions and descending ID order over RAGLEX versioned rows.
     */
    default PageResult<Map<String,Object>> selectPage(NoticePageReqVO reqVO) {
        String title=reqVO.getTitle();
        String pattern=title==null || title.isBlank()?null:
            "%"+title.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        long total=countStaffPage(pattern,reqVO.getStatus());
        if(total==0) return PageResult.empty();
        long offset=(reqVO.getPageNo()-1L)*reqVO.getPageSize();
        return new PageResult<>(selectStaffPage(pattern,reqVO.getStatus(),reqVO.getPageSize(),offset),total);
    }

    @Select("<script>select count(*) " + STAFF_JOIN + PAGE_FILTERS + "</script>")
    long countStaffPage(@Param("pattern") String pattern, @Param("status") Integer status);

    @Select("<script>" + STAFF_COLUMNS + STAFF_JOIN + PAGE_FILTERS
        + " order by n.id desc limit #{limit} offset #{offset}</script>")
    List<Map<String,Object>> selectStaffPage(@Param("pattern") String pattern,@Param("status") Integer status,
        @Param("limit") int limit,@Param("offset") long offset);
}

@TableName("community_notices")
class NoticeRow {
    @TableId(type = IdType.AUTO)
    Long id;
    Long ownerId;
    Integer revision;
    Integer draftVersion;
    Integer publishedVersion;
    Integer lastPublishRevision;
    Boolean withdrawn;
    Long parentNoticeId;
}

