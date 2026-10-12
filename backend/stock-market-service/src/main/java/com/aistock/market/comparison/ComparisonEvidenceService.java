package com.aistock.market.comparison;
import com.aistock.market.version.MarketVersionRepository;
import com.fasterxml.jackson.databind.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.aistock.market.comparison.ComparisonEvidenceRecords.*;

@Service
public class ComparisonEvidenceService {
    private final ComparisonEvidenceRepository repository;
    private final ComparisonEvidenceValidator validator;
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    public ComparisonEvidenceService(MarketVersionRepository market,Clock clock) {
        repository=new ComparisonEvidenceRepository(market,mapper,clock);
        validator=new ComparisonEvidenceValidator(clock);
    }
    public Publication publish(Candidate candidate) {
        if(candidate==null||candidate.operationId()==null||!candidate.operationId().matches("[A-Za-z0-9_-]{1,128}")
            ||candidate.rawVersionId()==null||candidate.instrumentId()==null)
            throw ComparisonEvidenceValidator.invalid("COMPARISON_REQUEST_INVALID");
        return repository.publish(candidate,hash(candidate),validator);
    }
    public Evidence version(UUID id){return repository.version(id);}
    private String hash(Candidate c){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(c)));}
        catch(Exception e){throw ComparisonEvidenceValidator.invalid("COMPARISON_REQUEST_INVALID");}
    }
}