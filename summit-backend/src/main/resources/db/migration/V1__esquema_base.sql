-- =====================================================================================================================
-- V1: el esquema de SUMMIT tal como lo armaba Hibernate (ddl-auto) antes de usar migraciones.
-- Solo corre en una base vacía (instalación nueva). Una base que ya tiene tablas se da por estar en esta versión
-- (spring.flyway.baseline-on-migrate) y arranca desde V2.
-- Generado desde las entidades; no editar: los cambios de esquema van en una migración nueva (V3, V4...).
-- =====================================================================================================================

    create table certificados_medicos (
        fecha_emision date not null,
        fecha_vencimiento date not null,
        fecha_revision datetime(6),
        id_certificado bigint not null auto_increment,
        revisado_por_id bigint,
        usuario_id bigint not null,
        estado_legal varchar(20) not null check ((estado_legal in ('VIGENTE','VENCIDO','RECHAZADO','PENDIENTE_REVISION'))),
        motivo_rechazo varchar(200),
        observaciones_patologias varchar(500),
        resumen_ia varchar(1000),
        archivo_url varchar(255) not null,
        primary key (id_certificado)
    ) engine=InnoDB;

    create table cierres_caja (
        cantidad_cobros integer not null,
        cantidad_gastos integer not null,
        diferencia decimal(12,2) not null,
        efectivo_contado decimal(12,2) not null,
        efectivo_esperado decimal(12,2) not null,
        egresos_efectivo decimal(12,2) not null,
        fondo_inicial decimal(12,2) not null,
        fondo_siguiente decimal(12,2) not null,
        ingresos_efectivo decimal(12,2) not null,
        retiro decimal(12,2) not null,
        total_egresos decimal(12,2) not null,
        total_ingresos decimal(12,2) not null,
        cerrado_por_id bigint,
        desde datetime(6) not null,
        hasta datetime(6) not null,
        id_cierre bigint not null auto_increment,
        observacion varchar(300),
        primary key (id_cierre)
    ) engine=InnoDB;

    create table cierres_caja_metodos (
        egresos decimal(12,2) not null,
        ingresos decimal(12,2) not null,
        cierre_id bigint not null,
        metodo_pago varchar(30) not null check ((metodo_pago in ('EFECTIVO','TRANSFERENCIA','MERCADO_PAGO','TARJETA_DEBITO','TARJETA_CREDITO','DEBITO_AUTOMATICO')))
    ) engine=InnoDB;

    create table clase_horarios (
        hora_fin time(0) not null,
        hora_inicio time(0) not null,
        clase_id bigint not null,
        id_horario bigint not null auto_increment,
        dia_semana varchar(15) not null check ((dia_semana in ('LUNES','MARTES','MIERCOLES','JUEVES','VIERNES','SABADO','DOMINGO'))),
        primary key (id_horario)
    ) engine=InnoDB;

    create table clases (
        activa bit not null,
        capacidad_maxima integer not null,
        id_clase bigint not null auto_increment,
        profesor_id bigint,
        nombre varchar(100) not null,
        descripcion varchar(300),
        primary key (id_clase)
    ) engine=InnoDB;

    create table comprobantes_fiscales (
        cae_vencimiento date,
        condicion_iva_receptor integer,
        doc_tipo integer,
        emisor_inicio_actividades date,
        fecha date,
        identificar_receptor bit not null,
        imp_iva decimal(12,2),
        imp_neto decimal(12,2),
        imp_total decimal(12,2) not null,
        intentos integer not null,
        nota_credito bit not null,
        punto_venta integer,
        servicio_desde date,
        servicio_hasta date,
        vencimiento_pago date,
        autorizado datetime(6),
        comprobante_asociado_id bigint,
        creado datetime(6) not null,
        doc_nro bigint,
        id_comprobante bigint not null auto_increment,
        numero bigint,
        pago_id bigint not null,
        proximo_intento datetime(6),
        solicitado_por_id bigint,
        version bigint not null,
        cuit_emisor varchar(11),
        cae varchar(14),
        ambiente varchar(15) not null check ((ambiente in ('SIMULADOR','HOMOLOGACION','PRODUCCION'))),
        estado varchar(15) not null check ((estado in ('PENDIENTE','ENVIANDO','INCIERTO','AUTORIZADO','RECHAZADO'))),
        tipo varchar(20) check ((tipo in ('FACTURA_B','NOTA_CREDITO_B','FACTURA_C','NOTA_CREDITO_C'))),
        emisor_condicion_iva varchar(30) check ((emisor_condicion_iva in ('MONOTRIBUTO','RESPONSABLE_INSCRIPTO'))),
        emisor_ingresos_brutos varchar(30),
        emisor_razon_social varchar(100),
        receptor_nombre varchar(120),
        emisor_domicilio varchar(150),
        motivo varchar(200),
        ultimo_error varchar(500),
        observaciones TEXT,
        ultima_respuesta TEXT,
        ultimo_pedido TEXT,
        primary key (id_comprobante)
    ) engine=InnoDB;

    create table configuracion_acceso (
        dias_gracia_certificado integer not null,
        dias_gracia_membresia integer not null,
        permitir_override_manual bit not null,
        requerir_certificado_medico bit not null,
        requerir_membresia_activa bit not null,
        id_configuracion bigint not null,
        primary key (id_configuracion)
    ) engine=InnoDB;

    create table congelamientos (
        anulado bit not null,
        desde date not null,
        dias_aplicados integer not null,
        hasta date not null,
        terminado_antes bit not null,
        fecha_registro datetime(6) not null,
        id_congelamiento bigint not null auto_increment,
        registrado_por_id bigint,
        suscripcion_id bigint not null,
        usuario_id bigint not null,
        motivo varchar(20) not null check ((motivo in ('VACACIONES','SALUD','OTRO'))),
        observacion varchar(200),
        primary key (id_congelamiento)
    ) engine=InnoDB;

    create table correcciones_turno (
        autor_id bigint not null,
        entrada_anterior datetime(6),
        entrada_nueva datetime(6),
        fecha datetime(6) not null,
        id_correccion bigint not null auto_increment,
        salida_anterior datetime(6),
        salida_nueva datetime(6),
        turno_id bigint not null,
        accion varchar(20) not null check ((accion in ('ALTA','CAMBIO','ANULACION'))),
        motivo varchar(200) not null,
        primary key (id_correccion)
    ) engine=InnoDB;

    create table datos_fiscales (
        identificar_socio bit not null,
        inicio_actividades date,
        punto_venta integer,
        id_datos bigint not null,
        cuit varchar(11),
        condicion_iva varchar(30) check ((condicion_iva in ('MONOTRIBUTO','RESPONSABLE_INSCRIPTO'))),
        ingresos_brutos varchar(30),
        razon_social varchar(100),
        domicilio_comercial varchar(150),
        primary key (id_datos)
    ) engine=InnoDB;

    create table datos_gimnasio (
        id_datos bigint not null,
        logo_actualizado datetime(6),
        whatsapp varchar(15),
        telefono varchar(25),
        instagram varchar(30),
        ciudad varchar(80),
        nombre varchar(80) not null,
        email varchar(100),
        direccion varchar(150),
        logo_url varchar(255),
        primary key (id_datos)
    ) engine=InnoDB;

    create table datos_gimnasio_horarios (
        abre time(0),
        cierra time(0),
        orden integer not null check ((orden>=0)),
        id_datos bigint not null,
        dia varchar(10) not null check ((dia in ('LUNES','MARTES','MIERCOLES','JUEVES','VIERNES','SABADO','DOMINGO'))),
        primary key (orden, id_datos)
    ) engine=InnoDB;

    create table debitos_automaticos (
        monto decimal(10,2) not null,
        proximo_cobro date,
        baja_por_id bigint,
        creado_por_id bigint,
        fecha_alta datetime(6) not null,
        fecha_baja datetime(6),
        id_debito bigint not null auto_increment,
        plan_id bigint not null,
        ultima_sincronizacion datetime(6),
        ultimo_cobro datetime(6),
        ultimo_rechazo datetime(6),
        usuario_id bigint not null,
        estado varchar(30) not null check ((estado in ('PENDIENTE_AUTORIZACION','ACTIVO','PAUSADO','CANCELADO'))),
        medio_pago varchar(40),
        mp_preapproval_id varchar(64),
        email_pagador varchar(100) not null,
        detalle_rechazo varchar(150),
        link_autorizacion varchar(500),
        primary key (id_debito)
    ) engine=InnoDB;

    create table descuentos (
        activo bit not null,
        valor decimal(10,2) not null,
        id_descuento bigint not null auto_increment,
        tipo varchar(20) not null check ((tipo in ('PORCENTAJE','MONTO_FIJO'))),
        nombre varchar(60) not null,
        primary key (id_descuento)
    ) engine=InnoDB;

    create table ejercicios (
        oculto bit default false not null,
        id_ejercicio bigint not null auto_increment,
        grupo_muscular varchar(30) not null check ((grupo_muscular in ('PECHO','ESPALDA','BICEPS','TRICEPS','HOMBROS','CUADRICEPS','ISQUIOS','GLUTEOS','PANTORRILLAS','ABDOMINALES','CORE'))),
        svg_target_id varchar(50),
        nombre varchar(100) not null,
        contraindicaciones_catalogo varchar(500),
        descripcion varchar(500),
        patologias_contraindicadas varchar(500),
        url_media varchar(255),
        primary key (id_ejercicio)
    ) engine=InnoDB;

    create table gastos (
        anulado bit not null,
        fuera_de_caja bit not null default 0 not null,
        monto decimal(12,2) not null,
        anulado_por_id bigint,
        fecha datetime(6) not null,
        fecha_anulacion datetime(6),
        id_gasto bigint not null auto_increment,
        registrado_por_id bigint,
        categoria varchar(20) not null check ((categoria in ('ALQUILER','SERVICIOS','SUELDOS','LIMPIEZA','MANTENIMIENTO','EQUIPAMIENTO','INSUMOS','IMPUESTOS','OTROS'))),
        metodo_pago varchar(30) not null check ((metodo_pago in ('EFECTIVO','TRANSFERENCIA','MERCADO_PAGO','TARJETA_DEBITO','TARJETA_CREDITO','DEBITO_AUTOMATICO'))),
        comprobante_nro varchar(50),
        descripcion varchar(200) not null,
        motivo_anulacion varchar(200),
        primary key (id_gasto)
    ) engine=InnoDB;

    create table intentos_cobro_tarjeta (
        monto decimal(10,2) not null,
        creado datetime(6) not null,
        id_intento bigint not null auto_increment,
        pago_id bigint,
        usuario_id bigint not null,
        estado varchar(15) not null check ((estado in ('ABIERTO','REGISTRADO','RECHAZADO'))),
        mp_estado varchar(30),
        mp_payment_id varchar(40),
        clave varchar(64) not null,
        registrado_por_email varchar(150),
        detalle TEXT not null,
        pedido TEXT not null,
        primary key (id_intento)
    ) engine=InnoDB;

    create table logs_asistencia (
        autorizado_por_id bigint,
        fecha_hora datetime(6) not null,
        id_log bigint not null auto_increment,
        usuario_id bigint not null,
        tipo_evento varchar(20) not null check ((tipo_evento in ('CHECKOUT','INGRESO_MOLINETE','INGRESO_EXCEPCION'))),
        resultado varchar(35) not null check ((resultado in ('PERMITIDO','DENEGADO_CUENTA_INACTIVA','DENEGADO_MEMBRESIA_CONGELADA','DENEGADO_CUOTA_VENCIDA','DENEGADO_LIMITE_SEMANAL','DENEGADO_CERTIFICADO_MEDICO'))),
        motivo_excepcion varchar(200),
        primary key (id_log)
    ) engine=InnoDB;

    create table pago_historial (
        descuento_monto decimal(10,2),
        matricula_monto decimal(10,2),
        monto_abonado decimal(10,2) not null,
        precio_lista decimal(10,2),
        vence_membresia date,
        fecha_pago datetime(6) not null,
        fecha_verificacion datetime(6),
        id_pago bigint not null auto_increment,
        plan_id bigint not null,
        registrado_por_id bigint,
        usuario_id bigint not null,
        verificado_por_id bigint,
        estado_pago varchar(20) not null default 'APROBADO' not null check ((estado_pago in ('PENDIENTE','APROBADO','RECHAZADO'))),
        metodo_pago varchar(30) not null check ((metodo_pago in ('EFECTIVO','TRANSFERENCIA','MERCADO_PAGO','TARJETA_DEBITO','TARJETA_CREDITO','DEBITO_AUTOMATICO'))),
        mp_payment_id varchar(40),
        comprobante_nro varchar(50),
        clave_idempotencia varchar(64),
        descuento_nombre varchar(120),
        primary key (id_pago)
    ) engine=InnoDB;

    create table perfiles_socio (
        fecha_nacimiento date,
        descuento_id bigint,
        foto_actualizada datetime(6),
        id_perfil bigint not null auto_increment,
        usuario_id bigint not null,
        genero varchar(20),
        ciudad varchar(80),
        domicilio varchar(150),
        objetivo varchar(150),
        observaciones varchar(500),
        foto_url varchar(255),
        primary key (id_perfil)
    ) engine=InnoDB;

    create table planes (
        activo bit not null,
        duracion_dias integer not null,
        precio_base decimal(10,2) not null,
        veces_por_semana integer,
        id_plan bigint not null auto_increment,
        nombre_plan varchar(50) not null,
        descripcion varchar(255),
        primary key (id_plan)
    ) engine=InnoDB;

    create table recuperaciones_password (
        creada datetime(6) not null,
        id_recuperacion bigint not null auto_increment,
        usada datetime(6),
        usuario_id bigint not null,
        vence datetime(6) not null,
        hash_token varchar(64) not null,
        primary key (id_recuperacion)
    ) engine=InnoDB;

    create table reglas_membresia (
        congelamiento_max_dias_anio integer not null,
        congelamiento_min_dias integer not null,
        matricula_monto decimal(10,2) not null,
        matricula_reinscripcion_dias integer not null,
        id_reglas bigint not null,
        primary key (id_reglas)
    ) engine=InnoDB;

    create table reservas_clases (
        fecha_clase date not null,
        fecha_reserva datetime(6) not null,
        horario_id bigint not null,
        id_reserva bigint not null auto_increment,
        usuario_id bigint not null,
        estado varchar(20) not null check ((estado in ('CONFIRMADA','CANCELADA','ASISTIO','AUSENTE'))),
        primary key (id_reserva)
    ) engine=InnoDB;

    create table rutina_ejercicios (
        descanso_segundos integer,
        dia_numero integer,
        orden integer,
        peso_sugerido_kg float(53),
        repeticiones integer,
        series integer,
        ejercicio_id bigint not null,
        id_rutina_ejercicio bigint not null auto_increment,
        rutina_id bigint not null,
        observaciones varchar(300),
        primary key (id_rutina_ejercicio)
    ) engine=InnoDB;

    create table rutinas (
        activa bit not null,
        fecha_creacion date not null,
        id_rutina bigint not null auto_increment,
        profesor_id bigint,
        socio_id bigint not null,
        nombre varchar(100) not null,
        objetivo varchar(255),
        primary key (id_rutina)
    ) engine=InnoDB;

    create table suscripciones (
        activa bit not null,
        fecha_inicio date not null,
        fecha_vencimiento date not null,
        id_suscripcion bigint not null auto_increment,
        plan_id bigint not null,
        usuario_id bigint not null,
        primary key (id_suscripcion)
    ) engine=InnoDB;

    create table tareas_seguimiento (
        fecha_referencia date,
        vence date not null,
        creada_por_id bigint,
        fecha_creacion datetime(6) not null,
        fecha_resolucion datetime(6),
        id_tarea bigint not null auto_increment,
        resuelta_por_id bigint,
        usuario_id bigint not null,
        canal varchar(20) check ((canal in ('WHATSAPP','LLAMADA','PRESENCIAL','EMAIL','OTRO'))),
        estado varchar(20) not null check ((estado in ('PENDIENTE','HECHA','DESCARTADA','RESUELTA'))),
        tipo varchar(20) not null check ((tipo in ('CUOTA_POR_VENCER','CUOTA_VENCIDA','APTO_POR_VENCER','INACTIVO','MANUAL'))),
        clave varchar(80),
        descripcion varchar(300) not null,
        nota varchar(300),
        primary key (id_tarea)
    ) engine=InnoDB;

    create table tickets_acceso_arca (
        id_ticket bigint not null auto_increment,
        vence datetime(6) not null,
        ambiente varchar(15) not null check ((ambiente in ('SIMULADOR','HOMOLOGACION','PRODUCCION'))),
        huella_certificado varchar(64) not null,
        firma TEXT not null,
        token TEXT not null,
        primary key (id_ticket)
    ) engine=InnoDB;

    create table turnos_personal (
        anulado bit not null,
        entrada datetime(6) not null,
        id_turno bigint not null auto_increment,
        log_entrada_id bigint,
        log_salida_id bigint,
        salida datetime(6),
        usuario_id bigint not null,
        origen varchar(20) not null check ((origen in ('RECEPCION','MANUAL'))),
        primary key (id_turno)
    ) engine=InnoDB;

    create table usuarios (
        debe_cambiar_password bit not null,
        fecha_creacion datetime(6),
        id_usuario bigint not null auto_increment,
        password_cambiada datetime(6),
        dni varchar(15) not null,
        estado varchar(20) not null check ((estado in ('ACTIVO','INACTIVO','PENDIENTE','SUSPENDIDO','CANCELADO'))),
        rol varchar(20) not null check ((rol in ('ADMIN','RECEPCION','PROFESOR','SOCIO'))),
        telefono varchar(25),
        email varchar(100) not null,
        nombre_completo varchar(100) not null,
        password varchar(255) not null,
        primary key (id_usuario)
    ) engine=InnoDB;

    alter table cierres_caja 
       add constraint UK4jcx8tq5tivhoemqej926b89r unique (desde);

    create index idx_comprobante_cola 
       on comprobantes_fiscales (ambiente, estado, proximo_intento);

    create index idx_comprobante_pago 
       on comprobantes_fiscales (pago_id);

    alter table comprobantes_fiscales 
       add constraint uk_comprobante_numero unique (ambiente, cuit_emisor, tipo, punto_venta, numero);

    create index idx_correcciones_turno 
       on correcciones_turno (turno_id);

    alter table debitos_automaticos 
       add constraint UK8fcr6u48n5ererft88u9kxm39 unique (mp_preapproval_id);

    alter table descuentos 
       add constraint UKm9biuuujyxuvwgpcysf0aoon7 unique (nombre);

    create index idx_intento_estado 
       on intentos_cobro_tarjeta (estado, creado);

    alter table intentos_cobro_tarjeta 
       add constraint UKehuyrmjqv7vsfx36lvqayuwb1 unique (clave);

    alter table pago_historial 
       add constraint UKjg3jhd0qhpv07djoyx5si7jbb unique (mp_payment_id);

    alter table pago_historial 
       add constraint UK96sltadcjc3jmgrrkxkhlwvl5 unique (clave_idempotencia);

    alter table perfiles_socio 
       add constraint UKdkuqpdypboygg6bjolqich7lj unique (usuario_id);

    alter table planes 
       add constraint UKkei83p0uh9966t9m12dnqvcdf unique (nombre_plan);

    alter table recuperaciones_password 
       add constraint UKiww82ub1hwy2bj1jh4psqiin9 unique (hash_token);

    alter table tareas_seguimiento 
       add constraint UK8exwuhs6bgi5jbcxmwgxa6xwf unique (clave);

    alter table tickets_acceso_arca 
       add constraint uk_ticket_arca unique (ambiente, huella_certificado);

    create index idx_turnos_personal_usuario 
       on turnos_personal (usuario_id, entrada);

    create index idx_turnos_personal_entrada 
       on turnos_personal (entrada);

    alter table usuarios 
       add constraint UKggd9d47p8x7m0ajavk1ayuyqs unique (dni);

    alter table usuarios 
       add constraint UKkfsp0s1tflm1cwlj8idhqsad0 unique (email);

    alter table certificados_medicos 
       add constraint FKr5ioe3b5eiwgret94bt9grlcr 
       foreign key (revisado_por_id) 
       references usuarios (id_usuario);

    alter table certificados_medicos 
       add constraint FKlpc8cohujygpeqwtgp6nc2rjq 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table cierres_caja 
       add constraint FKmqymq88tokf14g06getvpockc 
       foreign key (cerrado_por_id) 
       references usuarios (id_usuario);

    alter table cierres_caja_metodos 
       add constraint FK7lv1kvkxpjhu4vjcssmtscfk 
       foreign key (cierre_id) 
       references cierres_caja (id_cierre);

    alter table clase_horarios 
       add constraint FK6ikr7ke0btx6mok415r3lw8hk 
       foreign key (clase_id) 
       references clases (id_clase);

    alter table clases 
       add constraint FKtcyrkgrvpvoa5e5c59r1o8phn 
       foreign key (profesor_id) 
       references usuarios (id_usuario);

    alter table comprobantes_fiscales 
       add constraint FKfq20boswi7rxe2paycbscf3p8 
       foreign key (comprobante_asociado_id) 
       references comprobantes_fiscales (id_comprobante);

    alter table comprobantes_fiscales 
       add constraint FKt6n6dahxqu13l9v5hnik0j8ob 
       foreign key (pago_id) 
       references pago_historial (id_pago);

    alter table comprobantes_fiscales 
       add constraint FK9aph0j55u7mcjd7qe6d9r8lv3 
       foreign key (solicitado_por_id) 
       references usuarios (id_usuario);

    alter table congelamientos 
       add constraint FKilhu52s9nl56yhaf9xd23lhrc 
       foreign key (registrado_por_id) 
       references usuarios (id_usuario);

    alter table congelamientos 
       add constraint FKtj7gdsnra85bdi63mvjrlheuw 
       foreign key (suscripcion_id) 
       references suscripciones (id_suscripcion);

    alter table congelamientos 
       add constraint FKlku66t140oe5796fjf2bbmim8 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table correcciones_turno 
       add constraint FK1qpoxudglk3n43t03tcket4ph 
       foreign key (autor_id) 
       references usuarios (id_usuario);

    alter table correcciones_turno 
       add constraint FK58nqbn2maqd84nto980ffgriv 
       foreign key (turno_id) 
       references turnos_personal (id_turno);

    alter table datos_gimnasio_horarios 
       add constraint FK5xk5p6eiwwdp5foqxst3ng6dd 
       foreign key (id_datos) 
       references datos_gimnasio (id_datos);

    alter table debitos_automaticos 
       add constraint FKp8v4a0pmq0qy54b35eunknikx 
       foreign key (baja_por_id) 
       references usuarios (id_usuario);

    alter table debitos_automaticos 
       add constraint FK55xl6sfbf45pcbjmxstm1hxlp 
       foreign key (creado_por_id) 
       references usuarios (id_usuario);

    alter table debitos_automaticos 
       add constraint FKt04qu2rrj0qwers36xp7mq1n 
       foreign key (plan_id) 
       references planes (id_plan);

    alter table debitos_automaticos 
       add constraint FKcduuxvs68q16o51wd7oucafpn 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table gastos 
       add constraint FKc3n9fqkbrldh47b6xxwbbbg7p 
       foreign key (anulado_por_id) 
       references usuarios (id_usuario);

    alter table gastos 
       add constraint FKtj55rhsb5s80hiqw7hp2l5me2 
       foreign key (registrado_por_id) 
       references usuarios (id_usuario);

    alter table intentos_cobro_tarjeta 
       add constraint FKaotq30el391peb8e9lu2sgfjt 
       foreign key (pago_id) 
       references pago_historial (id_pago);

    alter table intentos_cobro_tarjeta 
       add constraint FK96p2wty0uslr71vtn1vfrjn67 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table logs_asistencia 
       add constraint FK78ao21lculp9smqv3okgy5p4d 
       foreign key (autorizado_por_id) 
       references usuarios (id_usuario);

    alter table logs_asistencia 
       add constraint FK418vvkflocadt8qxyamiqtis8 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table pago_historial 
       add constraint FKp01xivd40mt3jytb20c3fwcjb 
       foreign key (plan_id) 
       references planes (id_plan);

    alter table pago_historial 
       add constraint FK7qy91vhkef0p02rvr3wbnt3of 
       foreign key (registrado_por_id) 
       references usuarios (id_usuario);

    alter table pago_historial 
       add constraint FKpw8yvn63c4a9ihl6bk03k3o07 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table pago_historial 
       add constraint FKf1x3w1gosj3045mj6aq4tyc12 
       foreign key (verificado_por_id) 
       references usuarios (id_usuario);

    alter table perfiles_socio 
       add constraint FK6oo0obimft576fnn4dex5avcy 
       foreign key (descuento_id) 
       references descuentos (id_descuento);

    alter table perfiles_socio 
       add constraint FKk5r5b3v926r68kfx1p79lhtf9 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table recuperaciones_password 
       add constraint FKijxfh8ra6uhfbm1w7c6hp119x 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table reservas_clases 
       add constraint FKrgp3aytlpc8451rfqdpiryo3k 
       foreign key (horario_id) 
       references clase_horarios (id_horario);

    alter table reservas_clases 
       add constraint FKp8q7aifuqj0qdvfu0cebdfnhj 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table rutina_ejercicios 
       add constraint FKbh869u4tkw3592vpwxt689ca2 
       foreign key (ejercicio_id) 
       references ejercicios (id_ejercicio);

    alter table rutina_ejercicios 
       add constraint FK52eejaujhbbb5rruodotgtp4b 
       foreign key (rutina_id) 
       references rutinas (id_rutina);

    alter table rutinas 
       add constraint FKddfc9ou8rugaxek6ufjoqhaf8 
       foreign key (profesor_id) 
       references usuarios (id_usuario);

    alter table rutinas 
       add constraint FKscputdukdvahaabih45akdcns 
       foreign key (socio_id) 
       references usuarios (id_usuario);

    alter table suscripciones 
       add constraint FKi86qfsnbe3ig44wbarwgcpmyu 
       foreign key (plan_id) 
       references planes (id_plan);

    alter table suscripciones 
       add constraint FKrrsvcjm7l6p0pr4l8ehygsmuy 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table tareas_seguimiento 
       add constraint FK4kpv6pcsgyp4nhixj2jcnmi67 
       foreign key (creada_por_id) 
       references usuarios (id_usuario);

    alter table tareas_seguimiento 
       add constraint FKkjqbqh7graaey9l6tjybxs2uq 
       foreign key (resuelta_por_id) 
       references usuarios (id_usuario);

    alter table tareas_seguimiento 
       add constraint FKmjmocbna9pwgduoitsio62l9t 
       foreign key (usuario_id) 
       references usuarios (id_usuario);

    alter table turnos_personal 
       add constraint FKnj4masis41exqeeyjs2uo0mg7 
       foreign key (log_entrada_id) 
       references logs_asistencia (id_log);

    alter table turnos_personal 
       add constraint FK94h414a7oypdxxuxski2gsukw 
       foreign key (log_salida_id) 
       references logs_asistencia (id_log);

    alter table turnos_personal 
       add constraint FK51y7395e4j1svcjv6sxk07717 
       foreign key (usuario_id) 
       references usuarios (id_usuario);
