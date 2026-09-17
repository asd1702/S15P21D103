import type { FormEvent, KeyboardEvent } from "react";
import { LoaderCircle, Mic, Plus, SendHorizontal } from "lucide-react";
import style from "./ChatComposer.module.css";

interface ChatComposerProps {
  value: string;
  onChange: (value: string) => void;
  onSubmit: () => void;
  placeholder: string;
  disabled?: boolean;
  isSubmitting?: boolean;
  maxLength?: number;
  className?: string;
}

export default function ChatComposer({
  value,
  onChange,
  onSubmit,
  placeholder,
  disabled = false,
  isSubmitting = false,
  maxLength,
  className = "",
}: ChatComposerProps) {
  const canSubmit = !disabled && !isSubmitting && value.trim() !== "";

  const submit = () => {
    if (canSubmit) {
      onSubmit();
    }
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    submit();
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key !== "Enter" || event.nativeEvent.isComposing) {
      return;
    }

    event.preventDefault();
    submit();
  };

  return (
    <form className={`${style.composer} ${className}`} onSubmit={handleSubmit}>
      <button
        type="button"
        className={style.icon}
        aria-label="첨부"
        disabled={disabled}
      >
        <Plus size={22} />
      </button>
      <span className={style.divider} />
      <input
        className={style.input}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={handleKeyDown}
        placeholder={placeholder}
        aria-label={placeholder}
        disabled={disabled}
        readOnly={isSubmitting}
        maxLength={maxLength}
      />
      <button
        type="button"
        className={style.icon}
        aria-label="음성 입력"
        disabled={disabled}
      >
        <Mic size={22} />
      </button>
      <button
        type="submit"
        className={style.send}
        aria-label="전송"
        aria-busy={isSubmitting}
        disabled={!canSubmit}
      >
        {isSubmitting ? (
          <LoaderCircle className={style.spinner} size={20} />
        ) : (
          <SendHorizontal size={20} />
        )}
      </button>
    </form>
  );
}
