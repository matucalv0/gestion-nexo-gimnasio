package com.nexo.gestion.services;

import com.nexo.gestion.dto.ProductoCreateDTO;
import com.nexo.gestion.dto.ProductoDTO;
import com.nexo.gestion.dto.ProductoPatchDTO;
import com.nexo.gestion.entity.Producto;
import com.nexo.gestion.exceptions.EdicionDesactualizadaException;
import com.nexo.gestion.exceptions.ObjetoDuplicadoException;
import com.nexo.gestion.exceptions.ObjetoNoEncontradoException;
import com.nexo.gestion.repository.ProductoRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class ProductoService {
    private final ProductoRepository productoRepository;

    public ProductoService(ProductoRepository productoRepository){
        this.productoRepository = productoRepository;
    }

    private ProductoDTO convertirAProductoDTO(Producto producto) {
        return new ProductoDTO(
                producto.getIdProducto(),
                producto.getNombre(),
                producto.getPrecioSugerido(),
                producto.getStock(),
                producto.isActivo(),
                producto.getVersion()
        );
    }

    @Transactional
    public ProductoDTO registrarProducto(ProductoCreateDTO productoCreateDTO) {
        if (productoRepository.existsByNombre(productoCreateDTO.getNombre())) {
            throw new ObjetoDuplicadoException(productoCreateDTO.getNombre());
        }

        Producto producto = new Producto(productoCreateDTO.getNombre(), productoCreateDTO.getPrecioSugerido(), productoCreateDTO.getStock());

        Producto guardado =  productoRepository.save(producto);
        return convertirAProductoDTO(guardado);
    }

    @Transactional
    public ProductoDTO bajaProducto(Integer id){
        Producto producto = bloquearProducto(id);
        producto.setActivo(false);
        productoRepository.flush();
        return convertirAProductoDTO(producto);
    }

    public List<ProductoDTO> buscarProductos(){
        List<ProductoDTO> productos = new ArrayList<>();
        for (Producto producto: productoRepository.findAll()){
            ProductoDTO productoConvertido = convertirAProductoDTO(producto);
            productos.add(productoConvertido);
        }
        return productos;
    }

    public ProductoDTO buscarProductoPorId(Integer id){
        Producto guardado =  productoRepository.findById(id).orElseThrow(()-> new ObjetoNoEncontradoException(String.valueOf(id)));
        return convertirAProductoDTO(guardado);
    }

    @Transactional
    public ProductoDTO patchProducto(Integer id, ProductoPatchDTO productoDTO){
        Producto producto = bloquearProducto(id);
        EdicionDesactualizadaException.verificar(productoDTO.getVersion(), producto.getVersion());

        if (productoDTO.getStock() != null){producto.setStock(productoDTO.getStock());}
        if (productoDTO.getNombre() != null){producto.setNombre(productoDTO.getNombre());}
        if (productoDTO.getPrecioSugerido() != null){producto.setPrecioSugerido(productoDTO.getPrecioSugerido());}
        if (productoDTO.getActivo() != null){producto.setActivo(productoDTO.getActivo());}

        productoRepository.flush();
        return convertirAProductoDTO(producto);
    }

    private Producto bloquearProducto(Integer id) {
        return productoRepository.bloquearPorIdOrdenado(List.of(id)).stream().findFirst()
                .orElseThrow(() -> new ObjetoNoEncontradoException(String.valueOf(id)));
    }

    public List<ProductoDTO> buscarProductoPorIdOCodigo(String idOrNombre) {
        List<ProductoDTO> productos = new ArrayList<>();


        for (Producto p: productoRepository.buscarPorNombreOCodigo(idOrNombre)){
            productos.add(convertirAProductoDTO(p));
        }

        return productos;
    }
}
