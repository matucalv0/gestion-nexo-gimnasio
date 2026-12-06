package com.nexo.gestion.services;

import com.nexo.gestion.dto.MembresiaCreateDTO;
import com.nexo.gestion.dto.MembresiaDTO;
import com.nexo.gestion.dto.MembresiaPatchDTO;
import com.nexo.gestion.entity.Membresia;
import com.nexo.gestion.exceptions.EdicionDesactualizadaException;
import com.nexo.gestion.exceptions.ObjetoNoEncontradoException;
import com.nexo.gestion.repository.MembresiaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class MembresiaService {
    private final MembresiaRepository membresiaRepository;

    public MembresiaService(MembresiaRepository membresiaRepository){
        this.membresiaRepository = membresiaRepository;
    }

    private MembresiaDTO convertirAMembresiaDTO(Membresia membresia) {
        return new MembresiaDTO(
                membresia.getIdMembresia(),
                membresia.getDuracionDias(),
                membresia.getPrecioSugerido(),
                membresia.getNombre(),
                membresia.getTipoMembresia(),
                membresia.getAsistenciasPorSemana(),
                membresia.isActivo(),
                membresia.getVersion()
        );
    }


    @Transactional
    public MembresiaDTO registrarMembresia(MembresiaCreateDTO membresiaCreateDTO){
        Membresia membresia = new Membresia(membresiaCreateDTO.getNombre(), membresiaCreateDTO.getDuracionDias(), membresiaCreateDTO.getPrecioSugerido(), membresiaCreateDTO.getAsistenciasPorSemana(), membresiaCreateDTO.getTipoMembresia());
        Membresia guardada = membresiaRepository.save(membresia);
        return convertirAMembresiaDTO(guardada);
    }


    @Transactional
    public MembresiaDTO bajaMembresia(Integer id){
        Membresia membresia = membresiaRepository.findById(id).orElseThrow(() -> new ObjetoNoEncontradoException("id"));
        membresia.setActivo(false);
        membresiaRepository.flush();
        return convertirAMembresiaDTO(membresia);
    }

    @Transactional
    public MembresiaDTO patchMembresia(Integer id, MembresiaPatchDTO membresiaPatchDTO){
        Membresia membresia = membresiaRepository.findById(id).orElseThrow(()-> new ObjetoNoEncontradoException(String.valueOf(id)));
        EdicionDesactualizadaException.verificar(membresiaPatchDTO.getVersion(), membresia.getVersion());

        if (membresiaPatchDTO.getActivo() != null){membresia.setActivo(membresiaPatchDTO.getActivo());}
        if (membresiaPatchDTO.getDuracionDias() != null) {membresia.setDuracionDias(membresiaPatchDTO.getDuracionDias());}
        if (membresiaPatchDTO.getNombre() != null){membresia.setNombre(membresiaPatchDTO.getNombre());}
        if (membresiaPatchDTO.getPrecioSugerido() != null){membresia.setPrecioSugerido(membresiaPatchDTO.getPrecioSugerido());}
        if (membresiaPatchDTO.getTipoMembresia() != null){membresia.setTipoMembresia(membresiaPatchDTO.getTipoMembresia());}

        membresiaRepository.flush();
        return convertirAMembresiaDTO(membresia);
    }

    public MembresiaDTO buscarMembresiaPorId(Integer id){
        Membresia membresia =  membresiaRepository.findById(id).orElseThrow(() -> new ObjetoNoEncontradoException(String.valueOf(id)));
        return convertirAMembresiaDTO(membresia);
    }

    public List<MembresiaDTO> mostrarMembresias(){
        List<Membresia> membresias = membresiaRepository.findAllByOrderByNombreAsc();
        List<MembresiaDTO> membresiasDTO = new ArrayList<>();

        for (Membresia membresia: membresias){
            MembresiaDTO membresiaConvertida = convertirAMembresiaDTO(membresia);
            if (membresiaConvertida.estado()) {
                membresiasDTO.add(membresiaConvertida);
            }
        }

        return membresiasDTO;
    }













}
