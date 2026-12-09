-- =====================================================================================================================
-- V8: los profesores también entran por la cara (marca su entrada y su salida). El consentimiento para usar la cara deja
-- de estar en el perfil del socio y pasa a una tabla propia, que sirve para socios y profesores y además guarda quién lo
-- registró, cuándo se retiró y quién lo retiró (Ley 25.326: hay que poder acreditarlo). Los que ya estaban se copian.
-- =====================================================================================================================

    create table consentimientos_biometricos (
        fecha datetime(6) not null,
        fecha_retiro datetime(6),
        id_consentimiento bigint not null auto_increment,
        registrado_por_id bigint,
        retirado_por_id bigint,
        usuario_id bigint not null,
        primary key (id_consentimiento)
    ) engine=InnoDB;

    create index idx_consentimientos_usuario
       on consentimientos_biometricos (usuario_id);

    alter table consentimientos_biometricos
       add constraint fk_consentimientos_usuario
       foreign key (usuario_id)
       references usuarios (id_usuario);

    alter table consentimientos_biometricos
       add constraint fk_consentimientos_registrado_por
       foreign key (registrado_por_id)
       references usuarios (id_usuario);

    alter table consentimientos_biometricos
       add constraint fk_consentimientos_retirado_por
       foreign key (retirado_por_id)
       references usuarios (id_usuario);

    insert into consentimientos_biometricos (usuario_id, fecha)
        select usuario_id, consentimiento_biometrico
        from perfiles_socio
        where consentimiento_biometrico is not null;

    alter table perfiles_socio
       drop column consentimiento_biometrico;
