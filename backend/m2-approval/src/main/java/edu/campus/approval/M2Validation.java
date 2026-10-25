package edu.campus.approval;

import java.time.*;
import java.util.UUID;
import static edu.campus.approval.M2Models.*;

public final class M2Validation {
    public static final ZoneId CAMPUS_ZONE=ZoneId.of("Asia/Shanghai");
    private M2Validation() {}
    public static String text(String value,String field,int max,boolean required) {
        String clean=value==null?"":value.strip();
        if ((required && clean.isEmpty()) || clean.length()>max || clean.indexOf('\u0000')>=0)
            throw M2Exception.input(field+"不能为空或超出长度限制");
        return clean;
    }
    public static UUID key(String value) {
        if(value==null || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw M2Exception.input("Idempotency-Key 必须是完整 UUID");
        return UUID.fromString(value);
    }
    public static void window(OffsetDateTime start,OffsetDateTime end,Instant now) {
        if(start==null || end==null) throw M2Exception.input("请选择起止时间");
        var s=start.atZoneSameInstant(CAMPUS_ZONE); var e=end.atZoneSameInstant(CAMPUS_ZONE);
        long seconds=Duration.between(s,e).getSeconds();
        if(!s.toLocalDate().equals(e.toLocalDate()) || s.getMinute()!=0 || e.getMinute()!=0 || s.getSecond()!=0 || e.getSecond()!=0
            || s.getNano()!=0 || e.getNano()!=0 || seconds<3600 || seconds>14400 || !start.toInstant().isAfter(now)
            || s.getYear()>9999 || s.getYear()<2000)
            throw M2Exception.input("请选择未来同一天的整点时段，持续 1–4 小时（北京时间）");
    }
    public static ApplicationInput normalize(ApplicationInput input) {
        if(input==null || input.startsAt()==null || input.endsAt()==null) throw M2Exception.input("请填写完整申请信息");
        if(input.expectedAttendees()==null || input.expectedAttendees()<1) throw M2Exception.input("预计人数必须是正整数");
        return new ApplicationInput(text(input.roomCode(),"教室编号",64,true),input.startsAt().withOffsetSameInstant(ZoneOffset.UTC),
            input.endsAt().withOffsetSameInstant(ZoneOffset.UTC),text(input.activityName(),"活动名称",120,true),
            text(input.purpose(),"申请用途",1000,true),input.expectedAttendees(),text(input.remarks(),"备注",1000,false));
    }
}
