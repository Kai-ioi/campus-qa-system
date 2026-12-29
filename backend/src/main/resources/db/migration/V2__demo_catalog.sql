-- Catalog fixtures are independent of the future version and scope tables.
create table demo_catalog(
 code varchar(24) primary key, title varchar(150) not null, department_id bigint references sys_department(id),
 category_id bigint references kb_category(id), scope_label varchar(120) not null
);
insert into demo_catalog values
 ('DOC-13','2026—2027 学年校历',1,1,'2026—2027 学年'),
 ('DOC-02','关于编制 2026-2027-2 学期开课计划的通知',1,1,'本科生 · 第二学期'),
 ('DOC-03','宁波大学图书馆介绍',2,2,'主校区');
