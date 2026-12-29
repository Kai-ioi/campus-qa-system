package cn.edu.campus.qa;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Only explicit, normalized conditions are retained. Never infer a student's programme from login. */
record Intent(String topic, Map<String,String> slots, boolean ambiguous) {
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(20\\d{2}|\\d{2})[-—–~至/]+(20\\d{2}|\\d{2})(?!\\d)");
    private static final Pattern SINGLE = Pattern.compile("(?<!\\d)(20\\d{2})(年|级)");
    private static final Pattern COLLEGE = Pattern.compile("([\\p{IsHan}]{1,12}学院)");
    private static final Pattern LEVEL = Pattern.compile("本科|硕士|博士");
    private static final Set<String> CALENDAR = Set.of("winter","classes","arrival","holiday","calendar");


    static Intent parse(String raw, Intent previous) {
        String s=Normalizer.normalize(raw,Normalizer.Form.NFKC).replaceAll("[\\s\\p{Z}]+","");
        String topic=detect(s);
        Map<String,String> fields=new HashMap<>();
        if(s.contains("主校区")||s.contains("风华路校区"))fields.put("campus","主校区");
        var years=YEAR.matcher(s);
        if(years.find()){
            int a=2000+Integer.parseInt(years.group(1))%100, b=2000+Integer.parseInt(years.group(2))%100;
            if(b!=a+1 || years.find()) return new Intent(topic.isEmpty()&&previous!=null?previous.topic:topic,Map.of(),true);
            fields.put("academicYear",a+"-"+b);
        }else{
            var single=SINGLE.matcher(s);
            if(single.find()) fields.put(single.group(2).equals("级")?"cohort":"year",single.group(1));
        }
        if(s.matches(".*(第一学期|第?1学期|上学期|秋季学期).*"))fields.put("term","1");
        if(s.matches(".*(第二学期|第?2学期|下学期|春季学期).*"))fields.put("term","2");
        var level=LEVEL.matcher(s);
        while(level.find())fields.put("level",level.group());
        if(s.contains("新生"))fields.put("stage","新生");
        else if(s.matches(".*(老生|在学|在读).*"))fields.put("stage","在学");
        if(s.contains("北区")&&s.contains("东区"))return new Intent("building",Map.of(),false);
        if(s.contains("北区"))fields.put("zone","北区");
        if(s.contains("东区"))fields.put("zone","东区");
        var college=COLLEGE.matcher(s);
        if(s.contains("人文与传媒学院"))fields.put("college","人文与传媒学院");
        else if(college.find())fields.put("college",college.group(1));
        if(s.contains("国奖")||s.contains("国家奖学金"))fields.put("award","国家奖学金");
        if(s.contains("研究生")&&!fields.containsKey("level"))fields.put("group","研究生");
        if(s.contains("截止"))fields.put("detail","截止日期");
        boolean follow=topic.isEmpty() && previous!=null;
        if(follow){
            if(previous.topic.isEmpty())return new Intent("",Map.of(),false);
            if(fields.isEmpty()&&!s.matches(".*(开始|结束|最后一天|几号|哪天).*"))
                return new Intent(previous.topic,previous.slots,true);
            topic=previous.topic;
        }
        if(previous!=null && (topic.equals(previous.topic)||CALENDAR.contains(topic)&&CALENDAR.contains(previous.topic))){
            var old=new HashMap<>(previous.slots);
            if(!topic.equals(previous.topic))old.keySet().retainAll(Set.of("academicYear","term"));
            if(fields.containsKey("year")||fields.containsKey("academicYear")){
                old.remove("year"); old.remove("academicYear");
            }
            if(fields.containsKey("level")){
                if(!fields.get("level").equals(old.get("level")))old.remove("college");
                old.remove("group");
            }
            if(!follow && !fields.containsKey("award")){old.remove("award");old.remove("detail");}
            old.putAll(fields);fields=old;
        }
        return new Intent(topic,Map.copyOf(fields),false);
    }

    private static String detect(String s){
        if(s.matches(".*(成绩|审批|进度|办理到|馆藏|现在.*借|可借吗|能借吗|有没有这本|馆里有|有库存|在架|还有书).*"))return "live";
        if(s.contains("学生证"))return "card";
        if(s.matches(".*(失物招领|捡到.*(物品|东西|登记|交给|上交)).*"))return "lostFound";
        if(s.matches(".*(续借|借阅|借多久|借几天|借多长|借书|能借).*"))return "loan";
        if(s.matches(".*(奖学金|奖助|国奖|助学金).*"))return "award";
        if(s.contains("截止") && s.contains("学院"))return "deadline";
        if(s.contains("开课计划"))return "plan";
        if(s.contains("注册"))return "registration";
        if(s.matches(".*(电话|联系方式|联系号码).*"))return "phone";
        if(s.matches(".*(梅山|甬江|慈溪|其他校区|外校区|杭州湾|前洋|植物园校区).*"))return "outside";
        if(s.matches(".*南大?门.*"))return "gate";
        if(s.matches(".*(?<!\\d)[1一]号(教学)?楼.*"))return "building";
        if(s.matches(".*(地图|位置|怎么走|楼在哪).*"))return "location";
        if(s.matches(".*图书馆.*(介绍|基本信息|概况|简介).*"))return "library";
        if(s.contains("寒假"))return "winter";
        if(s.contains("暑假"))return "summer";
        if(s.contains("放假"))return "holiday";
        if(s.matches(".*(报到|报道).*"))return "arrival";
        if(s.matches(".*(上课|开课).*"))return "classes";
        if(s.matches(".*(开学|校历).*"))return "calendar";
        return "";
    }

    List<String> missing(){
        if(ambiguous)return List.of("confirmation");
        List<String> keys=switch(topic){
            case "winter" -> List.of("academicYear");
            case "classes","plan","registration" -> List.of("academicYear","term");
            case "arrival" -> List.of("cohort","level");
            case "building" -> List.of("zone");
            case "holiday" -> List.of("holidayType");
            case "award" -> {
                var names=new ArrayList<>(List.of("level"));
                if(!slots.containsKey("year")&&!slots.containsKey("academicYear"))names.add("assessmentYear");
                if("本科".equals(slots.get("level")))names.add("college");
                yield names;
            }
            default -> List.of();
        };
        return keys.stream().filter(k->!slots.containsKey(k)).toList();
    }
}
