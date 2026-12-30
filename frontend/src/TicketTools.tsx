import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {api} from './api'

export function Review({id,tags}:{id:string; tags:string[]}) {
  const cache = useQueryClient()
  const update = useMutation({
    mutationFn: (data: FormData) => {
      const url = '/tickets/' + id
      if (data.has('tags')) {
        const tags = String(data.get('tags')).split(',').map(t => t.trim()).filter(Boolean)
        return api(url + '/tags', {tags}, 'PUT')
      }
      return api(url + '/correction', {decision:data.get('decision'), reason:data.get('reason')})
    },
    onSuccess: () => cache.invalidateQueries({queryKey:['tickets']})
  })
  return <details>
    <summary className="cursor-pointer">Tags and AI review</summary>
    <form className="flex" onSubmit={e => {e.preventDefault(); update.mutate(new FormData(e.currentTarget))}}>
      <input aria-label="Ticket tags" name="tags" key={tags.join(',')} defaultValue={tags.join(', ')} placeholder="Up to 8 comma-separated tags"/>
      <button disabled={update.isPending}>Save tags</button>
    </form>
    <form className="flex flex-wrap" onSubmit={e => {e.preventDefault(); update.mutate(new FormData(e.currentTarget))}}>
      <select aria-label="Correct decision" name="decision" required defaultValue="">
        <option value="">Correct AI decision</option>
        {['RESOLVE','CLARIFY','ESCALATE','OUT_OF_SCOPE'].map(action => <option key={action}>{action}</option>)}
      </select>
      <input aria-label="Correction reason" required maxLength={1000} name="reason" placeholder="Explain your correction"/>
      <button disabled={update.isPending}>Save correction</button>
    </form>
    {update.isSuccess && <small role="status">Saved</small>}
    {update.error && <small role="alert">{update.error.message}</small>}
  </details>
}

export function Replies({text,draft}:{text:string;draft:(value:string)=>void}) {
  const path = '/tickets/replies'
  const replies = useQuery({queryKey:['replies'],queryFn:()=>api<{id:string;content:string}[]>(path)})
  const save = useMutation({
    mutationFn:(id:string | undefined) => id ? api(path + '/' + id, undefined, 'DELETE') : api(path,{content:text.trim()}),
    onSuccess:()=>replies.refetch()
  })
  return <details>
    <summary className="cursor-pointer">Saved replies</summary>
    <button disabled={!text.trim() || save.isPending} onClick={()=>save.mutate(undefined)}>Save current draft</button>
    {replies.data?.map(reply => <div className="flex" key={reply.id}>
      <button className="truncate" onClick={()=>draft(reply.content)}>{reply.content}</button>
      <button disabled={save.isPending} onClick={()=>save.mutate(reply.id)}>Remove</button>
    </div>)}
    {(save.error || replies.error) && <p role="alert">{(save.error || replies.error)?.message}</p>}
  </details>
}
