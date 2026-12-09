-- =====================================================================================================================
-- V11: el alta facial se renueva despacio con lecturas de los ingresos (RenovacionAlta), para que la cámara se adapte a
-- los cambios de la cara con los años sin rehacer el alta. renovada = 1: esta captura del alta salió de una lectura
-- reciente (fecha_creacion es la fecha de la renovación); 0: es una de las capturas originales del alta.
-- =====================================================================================================================

    alter table plantillas_faciales
       add column renovada bit not null default 0;
