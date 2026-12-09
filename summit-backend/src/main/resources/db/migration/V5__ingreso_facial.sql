-- =====================================================================================================================
-- V5: ingreso por reconocimiento facial.
-- - plantillas_faciales: los vectores de la cara de cada socio, cifrados (no se guardan fotos).
-- - logs_asistencia: cómo se identificó a quien entró (DNI o FACIAL) y con qué puntaje.
-- - perfiles_socio: cuándo dio el consentimiento por escrito para el ingreso facial (Ley 25.326).
-- =====================================================================================================================

    create table plantillas_faciales (
        puntaje float(53),
        fecha_creacion datetime(6) not null,
        id_plantilla bigint not null auto_increment,
        log_id bigint,
        usuario_id bigint not null,
        tipo varchar(10) not null check ((tipo in ('ALTA','RECIENTE'))),
        vector_cifrado varbinary(600) not null,
        primary key (id_plantilla)
    ) engine=InnoDB;

    create index idx_plantillas_usuario
       on plantillas_faciales (usuario_id);

    alter table plantillas_faciales
       add constraint fk_plantillas_faciales_usuario
       foreign key (usuario_id)
       references usuarios (id_usuario);

    alter table plantillas_faciales
       add constraint fk_plantillas_faciales_log
       foreign key (log_id)
       references logs_asistencia (id_log)
       on delete set null;

    -- Los ingresos que ya había fueron todos por DNI
    alter table logs_asistencia
       add column metodo varchar(10) not null default 'DNI' check ((metodo in ('DNI','FACIAL')));

    alter table logs_asistencia
       add column puntaje_facial float(53);

    alter table perfiles_socio
       add column consentimiento_biometrico datetime(6);
