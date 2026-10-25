SET NOCOUNT ON;
SELECT t.name, c.column_id, c.name,
  CASE WHEN ty.name IN ('nvarchar','nchar') THEN ty.name+'('+CASE WHEN c.max_length=-1 THEN 'MAX' ELSE CAST(c.max_length/2 AS varchar) END+')'
       WHEN ty.name IN ('varchar','char','varbinary','binary') THEN ty.name+'('+CASE WHEN c.max_length=-1 THEN 'MAX' ELSE CAST(c.max_length AS varchar) END+')'
       WHEN ty.name IN ('decimal','numeric') THEN ty.name+'('+CAST(c.precision AS varchar)+','+CAST(c.scale AS varchar)+')'
       WHEN ty.name IN ('datetime2','time') THEN ty.name+'('+CAST(c.scale AS varchar)+')'
       ELSE ty.name END,
  CASE WHEN c.is_nullable=1 THEN 'NULL' ELSE 'NOT NULL' END,
  CASE WHEN c.is_identity=1 THEN 'IDENTITY' ELSE '' END,
  ISNULL((SELECT 'PK' FROM sys.index_columns ic JOIN sys.indexes i ON i.object_id=ic.object_id AND i.index_id=ic.index_id WHERE i.is_primary_key=1 AND ic.object_id=c.object_id AND ic.column_id=c.column_id),''),
  ISNULL((SELECT TOP 1 OBJECT_NAME(fk.referenced_object_id)+'.'+COL_NAME(fk.referenced_object_id,fk.referenced_column_id) FROM sys.foreign_key_columns fk WHERE fk.parent_object_id=c.object_id AND fk.parent_column_id=c.column_id),''),
  ISNULL(REPLACE(REPLACE(dc.definition,'(',''),')',''),'')
FROM sys.tables t JOIN sys.columns c ON c.object_id=t.object_id JOIN sys.types ty ON ty.user_type_id=c.user_type_id
LEFT JOIN sys.default_constraints dc ON dc.object_id=c.default_object_id
WHERE t.is_ms_shipped=0
ORDER BY t.name, c.column_id;
