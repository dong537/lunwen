package cn.luwneshacha.platform.handbook;

import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController @RequestMapping("/api")
public class HandbookController {
  private final HandbookService service;
  public HandbookController(HandbookService service){this.service=service;}
  @PostMapping(value="/handbook-inspections",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.ACCEPTED)
  public ApiResponse<HandbookInspectionView> upload(@AuthenticationPrincipal CurrentUser user,@RequestParam MultipartFile file){return ApiResponse.ok(service.upload(user,file));}
  @GetMapping("/handbook-inspections")
  public ApiResponse<PageResponse<HandbookInspectionView>> mine(@AuthenticationPrincipal CurrentUser user,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return ApiResponse.ok(service.mine(user,page,size));}
  @GetMapping("/teacher/students/{studentId}/handbook-inspections")
  public ApiResponse<PageResponse<HandbookInspectionView>> studentHistory(@AuthenticationPrincipal CurrentUser user,@PathVariable long studentId,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return ApiResponse.ok(service.studentHistory(user,studentId,page,size));}
  @GetMapping("/handbook-inspections/{id}")
  public ApiResponse<HandbookInspectionView> detail(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID id){return ApiResponse.ok(service.detail(user,id));}
  @GetMapping("/handbook-inspections/{id}/original")
  public ResponseEntity<StreamingResponseBody> original(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID id){
    var plan=service.prepareDownload(user,id);
    StreamingResponseBody body=output->{try(var source=service.openDownload(plan)){source.stream().transferTo(output);}};
    return ResponseEntity.ok().contentType(MediaType.parseMediaType(HandbookFiles.DOCX))
        .header(HttpHeaders.CACHE_CONTROL,"private, no-store")
        .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(plan.filename(),StandardCharsets.UTF_8).build().toString()).body(body);
  }
  @GetMapping("/handbook-inspections/{id}/marked")
  public ResponseEntity<StreamingResponseBody> marked(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID id){
    var plan=service.prepareMarkedDownload(user,id);
    StreamingResponseBody body=output->{try(var source=service.openMarkedDownload(plan)){source.stream().transferTo(output);}};
    return ResponseEntity.ok().contentType(MediaType.parseMediaType(HandbookFiles.DOCX))
        .header(HttpHeaders.CACHE_CONTROL,"private, no-store")
        .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(plan.filename(),StandardCharsets.UTF_8).build().toString())
        .body(body);
  }
}
