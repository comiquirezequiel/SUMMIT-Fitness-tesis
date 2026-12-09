-- =====================================================================================================================
-- V7: el reconocimiento facial pasa a usar dos modelos juntos (SFace + Intel face-reidentification-retail-0095), y cada
-- vector tiene 384 números en vez de 128: cifrado ocupa 12 bytes de IV + 1.536 del vector + 16 de la etiqueta = 1.564.
-- Los vectores que ya estaban (de 128, 540 bytes cifrados) se conservan: summit-facial los reconoce por el tamaño y no
-- los usa; ese socio entra por la cara recién cuando se le rehace el alta (que borra los viejos).
-- =====================================================================================================================

    alter table plantillas_faciales
       modify column vector_cifrado varbinary(1600) not null;
